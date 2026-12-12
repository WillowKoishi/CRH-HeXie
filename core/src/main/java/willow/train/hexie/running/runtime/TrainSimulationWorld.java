package willow.train.hexie.running.runtime;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;
import willow.train.hexie.base.collision.CollisionProvider;
import willow.train.hexie.base.collision.SupportFrame;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Pose;
import willow.train.hexie.base.spatial.model.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.ConsistManager;
import willow.train.hexie.consist.ConsistStateCodec;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.BogeyMount;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.ConsistEnd;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.model.CouplingApproach;
import willow.train.hexie.consist.model.CouplingConnection;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingFacing;
import willow.train.hexie.consist.model.CouplingRules;
import willow.train.hexie.consist.model.DerailState;
import willow.train.hexie.consist.model.TrainCommand;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.running.dynamics.DefaultRailDynamicsSolver;
import willow.train.hexie.running.dynamics.DynamicsInput;
import willow.train.hexie.running.dynamics.DynamicsOutput;
import willow.train.hexie.running.dynamics.DynamicsSolver;
import willow.train.hexie.running.dynamics.DynamicsSolverRegistry;
import willow.train.hexie.running.dynamics.RouteBinding;
import willow.train.hexie.running.dynamics.TrainCollisionHull;
import willow.train.hexie.running.feedback.ConsistMotionStep;
import willow.train.hexie.running.feedback.TrainMotionFeedbackSink;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.BodyPose;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.BogeyPosition;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.EndpointPose;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.Solution;
import willow.train.hexie.running.sync.TrainMotionProtocol;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.track.engine.Direction;
import willow.train.hexie.track.engine.EdgeGeometry;
import willow.train.hexie.track.engine.Id;
import willow.train.hexie.track.engine.RegionKey;
import willow.train.hexie.track.engine.RegionPatch;
import willow.train.hexie.track.graph.TrackGeometry;
import willow.train.hexie.track.graph.TrackNetwork;
import willow.train.hexie.track.graph.TrackPath;
import willow.train.hexie.track.graph.TrackRoute;

/**
 * Pure-Java server/world simulation hub coordinating Z2 {@link ConsistManager}, Z3 {@link VehicleRuntime},
 * pluggable API-5 {@link DynamicsSolver}, outbound API-2 {@link TrainMotionFeedbackSink},
 * Z0 {@link SupportFrame}/{@link CollisionProvider} for player carry/anti-clipping, and binary client pose sync.
 */
public final class TrainSimulationWorld {
    private static final Logger LOG = Logger.getLogger(TrainSimulationWorld.class.getName());
    public static final PacketId POSE_SYNC_S2C = PacketId.hexie("running_consist_poses");
    public static final int MAX_POSE_SYNC_CARRIAGES = 10_000;
    public static final int MAX_POSE_SYNC_BOGEYS_PER_CARRIAGE = 128;
    public static final int MAX_POSE_SYNC_MODEL_ID_BYTES = 512;

    public static final class ConsistState {
        private final UUID trainId;
        private final String dimensionId;
        private final DynamicsSolverRegistry solvers;
        private VehicleRuntime runtime;
        private RouteBinding routeBinding;
        private String solverId; // null = follow DynamicsSolverRegistry.active()
        private Solution previousPlacement;
        private Solution currentPlacement;
        private List<UUID> lastOrderedCarriages = List.of();
        private List<Boolean> lastReversed = List.of();
        private Map<UUID, CarriageDefinition> lastMetaDefinitions = Map.of();
        private long metaRevision = 1L;
        private int routeRevision = 1;
        private double lastSpeedMps;
        private double lastAccelMps2;
        private boolean hitTrackEnd;
        private int manualSteer;
        private int appliedManualSteer;
        private int appliedSteerFirstIdx = -1;
        private int appliedSteerLastIdx = -1;
        private List<DirectedEdge> plannedRoute = List.of();
        private int plannedRouteRevision = 0;
        private int appliedPlannedRouteRevision = 0;
        private long lastCheckedTrackTopoRev = Long.MIN_VALUE;
        private int lastCheckedManualSteer = 0;
        private int lastCheckedPlannedRouteRev = -1;
        private long lastCheckedCommandHash = Long.MIN_VALUE;
        private int consecutiveZeroSpeedTicks = 0;
        private int cachedRequiredRegionsRouteRev = Integer.MIN_VALUE;
        private Set<RegionKey> cachedRequiredRegions = Set.of();

        ConsistState(UUID trainId, String dimensionId, VehicleRuntime runtime, RouteBinding routeBinding,
                     DynamicsSolverRegistry solvers) {
            this.trainId = trainId;
            this.dimensionId = dimensionId;
            this.solvers = solvers;
            this.runtime = runtime;
            this.routeBinding = routeBinding;
            this.currentPlacement = runtime.placement();
            this.previousPlacement = runtime.placement();
        }

        public UUID trainId() { return trainId; }
        public String dimensionId() { return dimensionId; }
        public VehicleRuntime runtime() { return runtime; }
        public RouteBinding routeBinding() { return routeBinding; }
        public String solverId() {
            if (solverId != null && !solverId.isBlank()) {
                return solverId;
            }
            DynamicsSolver active = solvers != null ? solvers.active() : null;
            return active != null ? active.id() : DefaultRailDynamicsSolver.ID;
        }
        public void setSolverId(String solverId) { this.solverId = Objects.requireNonNull(solverId); }
        public Solution previousPlacement() { return previousPlacement; }
        public Solution currentPlacement() { return currentPlacement; }
        public long metaRevision() { return metaRevision; }
        public int routeRevision() { return routeRevision; }
        public double lastSpeedMps() { return lastSpeedMps; }
        public double lastAccelMps2() { return lastAccelMps2; }
        public boolean hitTrackEnd() { return hitTrackEnd; }
        public int manualSteer() { return manualSteer; }
        public List<DirectedEdge> plannedRoute() { return plannedRoute; }

        void setRouteBinding(RouteBinding next) {
            boolean changed = (this.routeBinding == null) != (next == null)
                    || (this.routeBinding != null && next != null && !this.routeBinding.edges().equals(next.edges()));
            this.routeBinding = next;
            if (changed) {
                this.routeRevision++;
            }
        }

        void syncMetaSnapshot(ConsistTopology topology) {
            boolean changed = !lastOrderedCarriages.equals(topology.orderedCarriages())
                    || !lastReversed.equals(topology.reversed())
                    || !lastMetaDefinitions.equals(topology.definitions());
            lastOrderedCarriages = List.copyOf(topology.orderedCarriages());
            lastReversed = List.copyOf(topology.reversed());
            lastMetaDefinitions = topology.definitions();
            if (changed) {
                metaRevision++;
            }
        }
    }

    /** Read-only scalar motion snapshot paired with the L0 regions required for client-side solving. */
    public record TrainMotionSnapshot(
            TrainMotionProtocol.TrainMotionEntry entry,
            Set<RegionKey> requiredRegions,
            Point3 centerPos,
            String dimensionId) {
        public TrainMotionSnapshot {
            Objects.requireNonNull(entry, "entry");
            requiredRegions = Set.copyOf(requiredRegions);
            Objects.requireNonNull(centerPos, "centerPos");
            Objects.requireNonNull(dimensionId, "dimensionId");
        }
    }

    /** Lightweight client-side interpolated snapshot for one carriage + its bogeys. */
    public record ClientCarriagePose(
            UUID trainId,
            UUID carriageId,
            BodyPose bodyPose,
            Map<UUID, BogeySample> bogeys,
            double speedMps,
            DerailState.Status derailStatus
    ) {
        public record BogeySample(UUID bogeyId, String modelId, Point3 position, Point3 tangent, Point3 up,
                                  double wheelRpm, boolean reversed, Point3 bodyMount, double routeDistanceM) {
            /** Absolute pose packets do not carry a local track coordinate. */
            public BogeySample(UUID bogeyId, String modelId, Point3 position, Point3 tangent, Point3 up,
                               double wheelRpm, boolean reversed, Point3 bodyMount) {
                this(bogeyId, modelId, position, tangent, up, wheelRpm, reversed, bodyMount, Double.NaN);
            }
            public BogeySample(UUID bogeyId, String modelId, Point3 position, Point3 tangent, Point3 up, double wheelRpm) {
                this(bogeyId, modelId, position, tangent, up, wheelRpm, false, new Point3(0, 0, 0));
            }
            public BogeySample(UUID bogeyId, String modelId, Point3 position, Point3 tangent, Point3 up,
                               double wheelRpm, boolean reversed) {
                this(bogeyId, modelId, position, tangent, up, wheelRpm, reversed, new Point3(0, 0, 0));
            }
        }
    }

    private final ConsistManager consists;
    private final DynamicsSolverRegistry solvers;
    private final TrainMotionFeedbackSink.Registry feedbackSinks;
    private final Map<UUID, ConsistState> runtimes = new LinkedHashMap<>();
    private final Map<UUID, SupportFrame> prevSupportFrames = new HashMap<>();
    private final Map<UUID, SupportFrame> currSupportFrames = new HashMap<>();
    private record ActiveApproach(
            UUID trainA,
            ConsistEnd endA,
            UUID firstEndpoint,
            UUID trainB,
            ConsistEnd endB,
            UUID secondEndpoint,
            boolean reverseSecond,
            boolean autoContact
    ) {}

    private record MergeDomain(
            TrackPath targetPath,
            RouteBinding targetBinding,
            double firstOffset,
            double secondOffset,
            boolean reverseSecond
    ) {}

    private final List<RegionPatch> pendingTrackPatches = new ArrayList<>();
    private final List<ActiveApproach> activeApproaches = new ArrayList<>();
    private final Map<UUID, Double> pendingCouplingCabResets = new LinkedHashMap<>();

    /** Drains coupled consist IDs and minimum coupling brake demands awaiting cab desk synchronization. */
    public Map<UUID, Double> drainPendingCouplingCabResets() {
        if (pendingCouplingCabResets.isEmpty()) {
            return Map.of();
        }
        Map<UUID, Double> out = new LinkedHashMap<>(pendingCouplingCabResets);
        pendingCouplingCabResets.clear();
        return out;
    }
    private boolean committingApproach = false;
    private List<VehicleContactPreparation.ContactCandidate> lastContactCandidates = List.of();
    private long tickIndex = 0L;
    private volatile double accelerationMultiplier = 1.0;
    private volatile double brakingMultiplier = 1.0;
    private volatile double linePowerMultiplier = 1.5;

    public TrainSimulationWorld(ConsistManager consists,
                                DynamicsSolverRegistry solvers,
                                TrainMotionFeedbackSink.Registry feedbackSinks) {
        this.consists = Objects.requireNonNull(consists, "consists");
        this.solvers = Objects.requireNonNull(solvers, "solvers");
        this.feedbackSinks = Objects.requireNonNull(feedbackSinks, "feedbackSinks");
        this.consists.addLifecycleListener(new ConsistManager.LifecycleListener() {
            @Override
            public void onConsistCreated(ConsistTopology topology) {
                feedbackSinks.onConsistCreated(topology);
            }

            @Override
            public void onConsistChanged(ConsistTopology topology) {
                // Keep VehicleRuntime strictly synchronized when carriages are added/removed, reordered, or flipped 180°
                ConsistState state = runtimes.get(topology.trainId());
                if (state != null && !committingApproach) {
                    ActiveApproach active = findApproachForTrain(topology.trainId());
                    boolean orderOrFlipChanged = !state.lastOrderedCarriages.isEmpty()
                            && (!state.lastOrderedCarriages.equals(topology.orderedCarriages())
                            || !state.lastReversed.equals(topology.reversed()));
                    if (active != null) {
                        if (topology.derailState().isDerailed() || orderOrFlipChanged) {
                            separateApproachRuntimes(active);
                            state = runtimes.get(topology.trainId());
                        } else {
                            ConsistState partner = runtimes.get(
                                    active.trainA.equals(topology.trainId()) ? active.trainB : active.trainA);
                            if (partner != null) {
                                partner.currentPlacement = state.currentPlacement;
                            }
                            syncCarriageSpacesAndFrames(topology, state);
                            feedbackSinks.onConsistChanged(topology);
                            return;
                        }
                    }
                    if (state != null) {
                        Set<UUID> liveCars = new HashSet<>(topology.orderedCarriages());
                        Set<UUID> rtCars = state.currentPlacement.bodyPoses().keySet();
                        orderOrFlipChanged = !state.lastOrderedCarriages.isEmpty()
                                && (!state.lastOrderedCarriages.equals(topology.orderedCarriages())
                                || !state.lastReversed.equals(topology.reversed()));
                        if (!rtCars.equals(liveCars) || orderOrFlipChanged) {
                            for (UUID stale : rtCars) {
                                if (!liveCars.contains(stale)) {
                                    prevSupportFrames.remove(stale);
                                    currSupportFrames.remove(stale);
                                }
                            }
                            if (liveCars.isEmpty()) {
                                runtimes.remove(topology.trainId());
                            } else if (!orderOrFlipChanged && rtCars.containsAll(liveCars)) {
                                try {
                                    for (CouplingConnection conn : state.runtime.connections()) {
                                        UUID firstOwner = state.runtime.owner(conn.first());
                                        UUID secondOwner = state.runtime.owner(conn.second());
                                        if (!liveCars.contains(firstOwner) || !liveCars.contains(secondOwner)) {
                                            state.runtime.uncouple(conn.first());
                                        }
                                    }
                                    for (CouplingApproach approach : state.runtime.approaches()) {
                                        UUID firstOwner = state.runtime.owner(approach.first());
                                        UUID secondOwner = state.runtime.owner(approach.second());
                                        if (!liveCars.contains(firstOwner) || !liveCars.contains(secondOwner)) {
                                            state.runtime.cancelCoupling(approach.first());
                                        }
                                    }
                                    state.runtime = state.runtime.subsetPreservingPlacement(liveCars);
                                    state.currentPlacement = state.runtime.placement();
                                    state.previousPlacement = state.currentPlacement;
                                    state.syncMetaSnapshot(topology);
                                    syncCarriageSpacesAndFrames(topology, state);
                                } catch (RuntimeException ex) {
                                    TrackNetwork net = state.routeBinding != null ? state.routeBinding.network() : null;
                                    ConsistState restored = restoreConsistRuntime(topology, state.dimensionId, net,
                                            currentTrackAnchor(topology.trainId()).orElse(null));
                                    restored.solverId = state.solverId;
                                }
                            } else {
                                TrackNetwork net = state.routeBinding != null ? state.routeBinding.network() : null;
                                ConsistState restored = restoreConsistRuntime(topology, state.dimensionId, net,
                                        currentTrackAnchor(topology.trainId()).orElse(null));
                                restored.solverId = state.solverId;
                            }
                        } else if (state.lastOrderedCarriages.isEmpty()) {
                            state.lastOrderedCarriages = List.copyOf(topology.orderedCarriages());
                            state.lastReversed = List.copyOf(topology.reversed());
                            state.lastMetaDefinitions = topology.definitions();
                        } else {
                            state.syncMetaSnapshot(topology);
                        }
                    }
                }
                feedbackSinks.onConsistChanged(topology);
            }

            @Override
            public void onConsistSplit(UUID originalTrainId, ConsistTopology head, ConsistTopology tail) {
                ActiveApproach active = findApproachForTrain(originalTrainId);
                if (active != null) {
                    separateApproachRuntimes(active);
                }
                if (runtimes.containsKey(originalTrainId)) {
                    splitConsistRuntime(originalTrainId, head, tail);
                }
                feedbackSinks.onConsistChanged(head);
                feedbackSinks.onConsistCreated(tail);
            }

            @Override
            public void onConsistRemoved(UUID trainId) {
                ActiveApproach active = findApproachForTrain(trainId);
                if (active != null) {
                    separateApproachRuntimes(active);
                }
                ConsistState removed = runtimes.remove(trainId);
                if (removed != null) {
                    for (UUID cid : removed.currentPlacement.bodyPoses().keySet()) {
                        prevSupportFrames.remove(cid);
                        currSupportFrames.remove(cid);
                    }
                }
                feedbackSinks.onConsistRemoved(trainId);
            }
        });
    }

    public ConsistManager consists() { return consists; }
    public long tickIndex() { return tickIndex; }

    /** Configures world-level {@code VehicleConfig} dynamics and external traction power multipliers. */
    public void setDynamicsMultipliers(double acceleration, double braking, double linePower) {
        if (Double.isFinite(acceleration) && acceleration > 0.0) this.accelerationMultiplier = acceleration;
        if (Double.isFinite(braking) && braking > 0.0) this.brakingMultiplier = braking;
        if (Double.isFinite(linePower) && linePower >= 1.0) this.linePowerMultiplier = linePower;
    }

    public Optional<ConsistState> runtimeState(UUID trainId) {
        return Optional.ofNullable(runtimes.get(trainId));
    }

    /**
     * Updates the active manual turnout steering input ({@code -1} = left, {@code 0} = straight,
     * {@code +1} = right, expressed in the train's positive route direction) for {@code trainId}.
     */
    public void setManualSteer(UUID trainId, int steerInRouteDirection) {
        if (trainId == null) return;
        ConsistState state = runtimes.get(trainId);
        if (state != null) {
            state.manualSteer = Integer.compare(steerInRouteDirection, 0);
        }
    }

    /**
     * Supplies an optional advisory route plan (directed edges from an external automation/dispatch
     * backend such as Create {@code Navigation}) used for turnout selection when {@code manualSteer == 0}.
     * Passing {@code null} or an empty list clears any active plan.
     */
    public void setPlannedRoute(UUID trainId, List<DirectedEdge> edges) {
        if (trainId == null) return;
        ConsistState state = runtimes.get(trainId);
        if (state == null) return;
        List<DirectedEdge> next = (edges == null || edges.isEmpty()) ? List.of() : List.copyOf(edges);
        if (!state.plannedRoute.equals(next)) {
            state.plannedRoute = next;
            state.plannedRouteRevision++;
        }
    }

    /** Returns the active advisory route plan for {@code trainId}, or an empty list when none is set. */
    public List<DirectedEdge> plannedRoute(UUID trainId) {
        if (trainId == null) return List.of();
        ConsistState state = runtimes.get(trainId);
        return state == null ? List.of() : state.plannedRoute;
    }

    /**
     * Delegates to {@code trainId}'s active API-5 {@link DynamicsSolver} to translate a power
     * percentage cap ({@code powerFraction} in {@code (0, 1]}) into the corresponding CTCS speed
     * limit (km/h). Swapping the active {@link DynamicsSolver} automatically swaps this calculation.
     */
    public double resolvePowerFractionSpeedLimitKmh(UUID trainId, double powerFraction, double lineLimitKmh) {
        if (!Double.isFinite(lineLimitKmh) || lineLimitKmh <= 0.0) return 0.0;
        if (!Double.isFinite(powerFraction) || powerFraction >= 1.0) return lineLimitKmh;
        if (powerFraction <= 0.0) return 0.0;
        ConsistState state = trainId != null ? runtimes.get(trainId) : null;
        DynamicsSolver solver = resolveSolver(state);
        List<CarriageDefinition> defs = (state != null && state.runtime != null)
                ? state.runtime.definitions()
                : List.of();
        double limitMps = solver.resolvePowerFractionSpeedLimitMps(defs, powerFraction, lineLimitKmh / 3.6);
        return MathClamp.clamp(limitMps * 3.6, 0.0, lineLimitKmh);
    }

    private DynamicsSolver resolveSolver(ConsistState state) {
        if (solvers != null) {
            if (state != null && state.solverId != null && !state.solverId.isBlank()) {
                var explicit = solvers.find(state.solverId);
                if (explicit.isPresent()) return explicit.get();
            }
            DynamicsSolver active = solvers.active();
            if (active != null) return active;
        }
        return DefaultRailDynamicsSolver.INSTANCE;
    }

    /**
     * Updates a running carriage's canonical integer floor height ({@code 10..30}) live in
     * {@link VehicleRuntime}, refreshes {@link ConsistState#currentPlacement()} immediately,
     * persists canonical floor height and bogey cell payloads to {@link ConsistManager}, and
     * refreshes carriage spaces and support frames.
     */
    public boolean setCarriageFloorHeight(UUID trainId, UUID carriageId, int floorHeight) {
        if (!CarriageDefinition.validFloorHeight(floorHeight)) {
            throw new IllegalArgumentException("Floor height must be between "
                    + CarriageDefinition.MIN_FLOOR_HEIGHT + " and " + CarriageDefinition.MAX_FLOOR_HEIGHT
                    + ": " + floorHeight);
        }
        return setCarriageFloorOffset(trainId, carriageId, CarriageDefinition.floorOffsetForHeight(floorHeight));
    }

    /**
     * Updates a running carriage's physical floor height offset live via {@link VehicleRuntime#setFloorOffset},
     * immediately refreshes {@link ConsistState#currentPlacement()}, and persists canonical floor height back
     * into {@link ConsistManager} so changes survive save/reload and {@link #rearrangeConsist}.
     */
    public boolean setCarriageFloorOffset(UUID trainId, UUID carriageId, double offset) {
        int floorHeight = CarriageDefinition.floorHeightFromOffset(offset);
        double canonicalOffset = CarriageDefinition.floorOffsetForHeight(floorHeight);
        ConsistState st = runtimes.get(trainId);
        var topoOpt = consists.consist(trainId);
        if (st == null || topoOpt.isEmpty() || carriageId == null || !topoOpt.get().containsCarriage(carriageId)) {
            return false;
        }
        VehicleRuntime rt = st.runtime();
        VehicleRuntime.Car car = rt.car(carriageId);
        CarriageDefinition prevRuntimeDef = car.definition;
        Solution prevRuntimePlacement = rt.placement;
        Solution prevCurrentPlacement = st.currentPlacement;

        rt.setFloorOffset(carriageId, canonicalOffset);
        st.currentPlacement = rt.placement();
        ConsistTopology updatedTopo;
        try {
            updatedTopo = consists.setCarriageFloorHeight(trainId, carriageId, floorHeight);
        } catch (RuntimeException ex) {
            car.definition = prevRuntimeDef;
            rt.placement = prevRuntimePlacement;
            st.currentPlacement = prevCurrentPlacement;
            throw ex;
        }
        st.syncMetaSnapshot(updatedTopo);
        syncCarriageSpacesAndFrames(updatedTopo, st);
        return true;
    }

    /**
     * Shifts a running carriage's bogey mount live via {@link VehicleRuntime#shiftBogeyMount} (throwing
     * on coupling conflict without mutating state), immediately refreshes {@link ConsistState#currentPlacement()},
     * and persists the canonical un-flipped {@link CarriageDefinition} back into {@link ConsistManager}.
     *
     * <p>{@code shift} is expressed in canonical carriage-local coordinates ({@code -Z} = canonical front);
     * reversed carriages automatically rotate {@code shift} by 180 degrees around Y for the runtime solver.
     */
    public boolean shiftCarriageBogeyMount(UUID trainId, UUID carriageId, int bogeyIndex, Point3 shift) {
        Objects.requireNonNull(shift, "shift");
        ConsistState st = runtimes.get(trainId);
        var topoOpt = consists.consist(trainId);
        if (st == null || topoOpt.isEmpty() || carriageId == null || !topoOpt.get().containsCarriage(carriageId)) {
            return false;
        }
        ConsistTopology topo = topoOpt.get();
        boolean carReversed = isEffectiveCarriageReversed(topo, carriageId);
        Point3 runtimeShift = carReversed ? halfTurn(shift) : shift;

        VehicleRuntime rt = st.runtime();
        VehicleRuntime.Car car = rt.car(carriageId);
        CarriageDefinition prevRuntimeDef = car.definition;
        Solution prevRuntimePlacement = rt.placement;
        Solution prevCurrentPlacement = st.currentPlacement;
        Map<UUID, Double> prevMotionDistances = new LinkedHashMap<>(rt.motionDistances);
        Map<UUID, Double> prevCarDistances = new LinkedHashMap<>(rt.cars.size() * 2);
        for (VehicleRuntime.Car c : rt.cars.values()) {
            prevCarDistances.put(c.definition.id(), c.distance);
        }
        long prevRevision = rt.consistRevision;
        String prevConstraintFailure = rt.constraintFailure;

        rt.shiftBogeyMount(carriageId, bogeyIndex, runtimeShift);
        st.currentPlacement = rt.placement();
        CarriageDefinition canonicalUpdated = canonicalFromRuntime(rt.definition(carriageId), carReversed);
        ConsistTopology updatedTopo;
        try {
            updatedTopo = consists.updateCarriageDefinition(carriageId, canonicalUpdated);
        } catch (RuntimeException ex) {
            car.definition = prevRuntimeDef;
            rt.placement = prevRuntimePlacement;
            rt.motionDistances.clear();
            rt.motionDistances.putAll(prevMotionDistances);
            for (VehicleRuntime.Car c : rt.cars.values()) {
                Double prevDist = prevCarDistances.get(c.definition.id());
                if (prevDist != null) c.distance = prevDist;
            }
            rt.consistRevision = prevRevision;
            rt.constraintFailure = prevConstraintFailure;
            st.currentPlacement = prevCurrentPlacement;
            throw ex;
        }
        st.syncMetaSnapshot(updatedTopo);
        syncCarriageSpacesAndFrames(updatedTopo, st);
        return true;
    }

    /**
     * Updates one bogey's canonical {@code reversed} flag live in {@link VehicleRuntime} without
     * disturbing placement, speed, or couplings, persists the canonical un-flipped
     * {@link CarriageDefinition} back into {@link ConsistManager}, and refreshes carriage spaces
     * and support frames.
     */
    public boolean setCarriageBogeyReversed(UUID trainId, UUID carriageId, int bogeyIndex, boolean reversed) {
        ConsistState st = runtimes.get(trainId);
        var topoOpt = consists.consist(trainId);
        if (st == null || topoOpt.isEmpty() || carriageId == null || !topoOpt.get().containsCarriage(carriageId)) {
            return false;
        }
        ConsistTopology topo = topoOpt.get();
        boolean carReversed = isEffectiveCarriageReversed(topo, carriageId);
        boolean runtimeReversed = carReversed ? !reversed : reversed;

        VehicleRuntime rt = st.runtime();
        VehicleRuntime.Car car = rt.car(carriageId);
        CarriageDefinition prevRuntimeDef = car.definition;
        long prevRevision = rt.consistRevision;

        CarriageDefinition updatedRuntimeDef = prevRuntimeDef.withBogeyReversed(bogeyIndex, runtimeReversed);
        if (updatedRuntimeDef != prevRuntimeDef) {
            car.definition = updatedRuntimeDef;
            rt.consistRevision++;
        }
        CarriageDefinition canonicalUpdated = canonicalFromRuntime(rt.definition(carriageId), carReversed);
        ConsistTopology updatedTopo;
        try {
            updatedTopo = consists.updateCarriageDefinition(carriageId, canonicalUpdated);
        } catch (RuntimeException ex) {
            car.definition = prevRuntimeDef;
            rt.consistRevision = prevRevision;
            throw ex;
        }
        st.syncMetaSnapshot(updatedTopo);
        syncCarriageSpacesAndFrames(updatedTopo, st);
        return true;
    }

    /**
     * Convenience overload of {@link #rearrangeConsist(UUID, List, List, Set)} deriving {@code flippedNow}
     * from the XOR of previous and target {@link ConsistTopology#reversed()} flags.
     */
    public boolean rearrangeConsist(UUID trainId, List<UUID> orderedHighToLow, List<Boolean> nextReversed) {
        Objects.requireNonNull(orderedHighToLow, "orderedHighToLow");
        Objects.requireNonNull(nextReversed, "nextReversed");
        var topoOpt = consists.consist(trainId);
        if (!runtimes.containsKey(trainId) || topoOpt.isEmpty()) return false;
        ConsistTopology topo = topoOpt.get();
        if (orderedHighToLow.size() != nextReversed.size()) {
            throw new IllegalArgumentException("INVALID_CONSIST:size");
        }
        Set<UUID> flippedNow = new HashSet<>();
        for (int i = 0; i < orderedHighToLow.size(); i++) {
            UUID cid = Objects.requireNonNull(orderedHighToLow.get(i), "orderedHighToLow[" + i + "]");
            Boolean nextRev = Objects.requireNonNull(nextReversed.get(i), "nextReversed[" + i + "]");
            if (!topo.containsCarriage(cid)) {
                throw new IllegalArgumentException("INVALID_CONSIST:unknown");
            }
            if (topo.isCarriageReversed(cid) != nextRev) {
                flippedNow.add(cid);
            }
        }
        return rearrangeConsist(trainId, orderedHighToLow, nextReversed, flippedNow);
    }

    /**
     * Atomically reorders and/or flips carriages 180 degrees inside a stopped connected consist by driving
     * {@link VehicleRuntime#rearrangeConsist(List, Set)} directly, updating topology, coupler
     * connections, and live world poses in lockstep while keeping canonical un-flipped
     * {@link CarriageDefinition}s in {@link ConsistManager} untouched (never double-flipping!).
     *
     * @throws IllegalStateException if the train is derailed, moving, or has an active coupling approach
     * @throws IllegalArgumentException if couplers are incompatible or geometry overflows the route
     */
    public boolean rearrangeConsist(UUID trainId, List<UUID> orderedHighToLow,
                                    List<Boolean> nextReversed, Set<UUID> flippedNow) {
        Objects.requireNonNull(orderedHighToLow, "orderedHighToLow");
        Objects.requireNonNull(nextReversed, "nextReversed");
        Objects.requireNonNull(flippedNow, "flippedNow");
        ConsistState st = runtimes.get(trainId);
        var topoOpt = consists.consist(trainId);
        if (st == null || topoOpt.isEmpty()) return false;
        ConsistTopology topo = topoOpt.get();
        if (orderedHighToLow.size() != nextReversed.size()) {
            throw new IllegalArgumentException("INVALID_CONSIST:size");
        }
        if (topo.derailState().isDerailed()) {
            throw new IllegalStateException("TRAIN_DERAILED");
        }
        for (int i = 0; i < orderedHighToLow.size(); i++) {
            UUID cid = Objects.requireNonNull(orderedHighToLow.get(i), "orderedHighToLow[" + i + "]");
            Boolean nextRev = Objects.requireNonNull(nextReversed.get(i), "nextReversed[" + i + "]");
            if (!topo.containsCarriage(cid)) {
                throw new IllegalArgumentException("INVALID_CONSIST:unknown");
            }
            boolean expectedFlip = topo.isCarriageReversed(cid) != nextRev;
            if (flippedNow.contains(cid) != expectedFlip) {
                throw new IllegalArgumentException("INVALID_CONSIST:flip_mismatch");
            }
        }

        VehicleRuntime rearranged = st.runtime.rearrangeConsist(orderedHighToLow, flippedNow);
        List<CouplingConnection> newConnections = rearranged.connections();

        VehicleRuntime prevRuntime = st.runtime;
        Solution prevCurrent = st.currentPlacement;
        Solution prevPrevious = st.previousPlacement;
        List<UUID> prevOrder = st.lastOrderedCarriages;
        List<Boolean> prevRev = st.lastReversed;

        st.runtime = rearranged;
        st.currentPlacement = rearranged.placement();
        st.previousPlacement = st.currentPlacement;
        st.lastOrderedCarriages = List.copyOf(orderedHighToLow);
        st.lastReversed = List.copyOf(nextReversed);
        long prevMetaRev = st.metaRevision;
        Map<UUID, CarriageDefinition> prevMetaDefs = st.lastMetaDefinitions;

        ConsistTopology updatedTopo;
        try {
            updatedTopo = consists.rearrangeConsist(trainId, orderedHighToLow, nextReversed, newConnections);
        } catch (RuntimeException ex) {
            st.runtime = prevRuntime;
            st.currentPlacement = prevCurrent;
            st.previousPlacement = prevPrevious;
            st.lastOrderedCarriages = prevOrder;
            st.lastReversed = prevRev;
            st.metaRevision = prevMetaRev;
            st.lastMetaDefinitions = prevMetaDefs;
            throw ex;
        }
        st.lastMetaDefinitions = updatedTopo.definitions();
        st.metaRevision++;
        syncCarriageSpacesAndFrames(updatedTopo, st);
        return true;
    }

    /** Returns the broad-phase approaching coupler candidates detected on the most recent {@link #tick}. */
    public List<VehicleContactPreparation.ContactCandidate> lastContactCandidates() {
        return lastContactCandidates;
    }

    public Collection<ConsistState> allRuntimeStates() {
        return Collections.unmodifiableCollection(runtimes.values());
    }

    public void enqueueTrackPatch(RegionPatch patch) {
        if (patch != null) pendingTrackPatches.add(patch);
    }

    private static final double INITIAL_ROUTE_LOOKAHEAD_M = 256.0;
    private static final double ROUTE_EXTEND_MARGIN_M = 64.0;
    private static final double ROUTE_EXTEND_CHUNK_M = 192.0;
    private static final double ROUTE_TRIM_THRESHOLD_M = 320.0;
    private static final double ROUTE_KEEP_MARGIN_M = 128.0;
    private static final double AUTO_CONTACT_SEPARATION_MARGIN_M = VehicleContactPreparation.NEARBY_MARGIN + 1.0;
    private static final double AUTO_CONTACT_RETREATING_MARGIN_M = VehicleContactPreparation.NEARBY_MARGIN + 0.25;
    private static final double AUTO_CONTACT_OVERSHOOT_MARGIN_M = 0.5;

    /**
     * Attaches a consist onto an explicit, already-ordered chain of connected {@link DirectedEdge}s
     * (e.g., exact migrated {@code HeXieMotion.Route} corridor), extending backward and forward by
     * {@link #INITIAL_ROUTE_LOOKAHEAD_M} while keeping every explicit edge intact so turnouts behind
     * the lead carriage never divert or shift the consist.
     *
     * @param anchorRouteDistanceM lead carriage center distance measured from the start of {@code explicitEdges.get(0)}
     * @param allowOffTrackFallback if {@code false}, throws on failure instead of spawning an off-track straight consist
     */
    public ConsistState attachConsistToExplicitRoute(
            ConsistTopology topology,
            String dimensionId,
            TrackNetwork network,
            List<DirectedEdge> explicitEdges,
            double anchorRouteDistanceM,
            boolean allowOffTrackFallback) {
        Objects.requireNonNull(topology, "topology");
        Objects.requireNonNull(dimensionId, "dimensionId");
        if (network == null || explicitEdges == null || explicitEdges.isEmpty()) {
            if (!allowOffTrackFallback) {
                throw new IllegalArgumentException("No valid track network or explicit route edges");
            }
            return attachConsistToTrack(topology, dimensionId, null, null, 0.0);
        }

        List<DirectedEdge> clean = new ArrayList<>(explicitEdges.size());
        for (DirectedEdge de : explicitEdges) {
            if (de == null || !network.hasEdge(de.edgeId())) {
                break;
            }
            if (!clean.isEmpty()) {
                DirectedEdge prev = clean.get(clean.size() - 1);
                EdgeGeometry prevGeo = network.graph().geometry(prev.edgeId());
                EdgeGeometry nextGeo = network.graph().geometry(de.edgeId());
                long exitNode = prev.direction() == Direction.FORWARD ? prevGeo.toNode() : prevGeo.fromNode();
                long enterNode = de.direction() == Direction.FORWARD ? nextGeo.fromNode() : nextGeo.toNode();
                if (exitNode != enterNode) {
                    break;
                }
            }
            clean.add(de);
        }
        if (clean.isEmpty()) {
            if (!allowOffTrackFallback) {
                throw new IllegalArgumentException("Explicit route contained no valid connected edges");
            }
            return attachConsistToTrack(topology, dimensionId, null, null, 0.0);
        }

        double lookaheadM = requiredRouteLookahead(topology);
        List<DirectedEdge> prefix = List.of();
        double prefixLen = 0.0;
        List<DirectedEdge> backWalk = network.walkForward(
                clean.get(0).reverse(), lookaheadM, Set.of(), 0);
        if (!backWalk.isEmpty()) {
            List<DirectedEdge> reversed = new ArrayList<>(backWalk.size());
            for (int i = backWalk.size() - 1; i >= 0; i--) {
                DirectedEdge de = backWalk.get(i).reverse();
                reversed.add(de);
                prefixLen += network.arcLength(de.edgeId()).length();
            }
            prefix = reversed;
        }
        List<DirectedEdge> suffix = network.walkForward(
                clean.get(clean.size() - 1), lookaheadM, Set.of(), 0);

        List<DirectedEdge> ordered = new ArrayList<>(prefix.size() + clean.size() + suffix.size());
        ordered.addAll(prefix);
        ordered.addAll(clean);
        ordered.addAll(suffix);

        List<TrackRoute.DirectedSegment> segs = new ArrayList<>(ordered.size());
        for (DirectedEdge de : ordered) {
            segs.add(new TrackRoute.DirectedSegment(
                    network.arcLength(de.edgeId()), de.direction() == Direction.BACKWARD));
        }
        TrackRoute route = TrackRoute.directed(segs);
        RouteBinding binding = new RouteBinding(dimensionId, route, List.copyOf(ordered), network);
        double anchorDist = prefixLen + anchorRouteDistanceM;

        VehicleRuntime runtime;
        try {
            runtime = buildRuntimeOnPath(topology, route, anchorDist);
        } catch (RuntimeException ex) {
            if (!allowOffTrackFallback) {
                throw ex;
            }
            LOG.log(Level.WARNING, "Explicit track route invalid for consist " + topology.trainId()
                    + " (" + ex.getMessage() + "); falling back to anchored straight path at saved world pose.");
            binding = null;
            TrackPath fallbackPath = anchoredStraightPathFor(topology);
            runtime = buildRuntimeOnPath(topology, fallbackPath, 0.0);
        }

        ConsistState existing = runtimes.get(topology.trainId());
        ConsistState state = new ConsistState(topology.trainId(), dimensionId, runtime, binding, solvers);
        if (existing != null) {
            state.metaRevision = existing.metaRevision + 1L;
            state.routeRevision = existing.routeRevision + 1;
        }
        state.lastOrderedCarriages = List.copyOf(topology.orderedCarriages());
        state.lastReversed = List.copyOf(topology.reversed());
        state.lastMetaDefinitions = topology.definitions();
        runtimes.put(topology.trainId(), state);
        syncCarriageSpacesAndFrames(topology, state);
        return state;
    }

    private static double requiredRouteLookahead(ConsistTopology topology) {
        if (topology == null) return INITIAL_ROUTE_LOOKAHEAD_M;
        double totalLen = 0.0;
        for (UUID cid : topology.orderedCarriages()) {
            CarriageDefinition def = topology.definitions().get(cid);
            if (def != null) {
                totalLen += def.frontExtent() + def.rearExtent() + 2.0;
            }
        }
        return Math.max(INITIAL_ROUTE_LOOKAHEAD_M, totalLen + 128.0);
    }

    /** Returns true when {@code trainId} currently has a live bound {@link TrackNetwork} route. */
    public boolean isBoundToTrack(UUID trainId) {
        ConsistState state = trainId == null ? null : runtimes.get(trainId);
        return state != null && state.routeBinding != null;
    }

    /**
     * Attaches a newly deployed consist onto a full connected Z1 {@link TrackNetwork} route starting at
     * {@code startEdge} + {@code arcOffsetMeters}, walking backward and forward across connected edges so
     * multi-block tracks form one continuous route with exact rigid placement and world poses.
     */
    public ConsistState attachConsistToTrack(ConsistTopology topology, String dimensionId,
                                             TrackNetwork network, DirectedEdge startEdge, double arcOffsetMeters) {
        Objects.requireNonNull(topology, "topology");
        Objects.requireNonNull(dimensionId, "dimensionId");

        TrackPath path;
        RouteBinding binding = null;
        double anchorDist = arcOffsetMeters;
        if (network != null && startEdge != null && network.hasEdge(startEdge.edgeId())) {
            double lookaheadM = requiredRouteLookahead(topology);
            TrackNetwork.ConnectedRoute connected = network.buildConnectedRoute(
                    startEdge, arcOffsetMeters, lookaheadM, lookaheadM);
            path = connected.route();
            binding = new RouteBinding(dimensionId, connected.route(), connected.edges(), network);
            anchorDist = connected.anchorRouteDistanceM();
        } else {
            path = anchoredStraightPathFor(topology);
            anchorDist = 0.0;
        }

        VehicleRuntime runtime;
        try {
            runtime = buildRuntimeOnPath(topology, path, anchorDist);
        } catch (RuntimeException ex) {
            if (binding != null && savedLeadWorldPosition(topology) != null) {
                LOG.log(Level.WARNING, "Track path too short or invalid for consist " + topology.trainId()
                        + " (" + ex.getMessage() + "); falling back to anchored straight path at saved world pose.");
                binding = null;
                path = anchoredStraightPathFor(topology);
                runtime = buildRuntimeOnPath(topology, path, 0.0);
            } else {
                throw ex;
            }
        }
        ConsistState existing = runtimes.get(topology.trainId());
        ConsistState state = new ConsistState(topology.trainId(), dimensionId, runtime, binding, solvers);
        if (existing != null) {
            state.metaRevision = existing.metaRevision + 1L;
            state.routeRevision = existing.routeRevision + 1;
        }
        state.lastOrderedCarriages = List.copyOf(topology.orderedCarriages());
        state.lastReversed = List.copyOf(topology.reversed());
        state.lastMetaDefinitions = topology.definitions();
        runtimes.put(topology.trainId(), state);
        syncCarriageSpacesAndFrames(topology, state);
        return state;
    }

    /**
     * Restores a persisted consist onto its exact saved {@link ConsistStateCodec.TrackAnchor}, falling back to
     * nearest track edge in {@code network} near its saved world pose, and finally an anchored world-position
     * straight path (NEVER teleporting back to world origin {@code (0,0,0)}).
     */
    public ConsistState restoreConsistRuntime(ConsistTopology topology, String dimensionId,
                                              TrackNetwork network, ConsistStateCodec.TrackAnchor savedAnchor) {
        Objects.requireNonNull(topology, "topology");
        String effectiveDim = (savedAnchor != null && !savedAnchor.dimensionId().isBlank())
                ? savedAnchor.dimensionId()
                : (dimensionId == null || dimensionId.isBlank() ? topology.dimensionId() : dimensionId);

        if (network != null) {
            if (savedAnchor != null && network.hasEdge(savedAnchor.edgeId())) {
                DirectedEdge edge = new DirectedEdge(savedAnchor.edgeId(),
                        savedAnchor.backward() ? Direction.BACKWARD : Direction.FORWARD);
                return attachConsistToTrack(topology, effectiveDim, network, edge, savedAnchor.arcOffsetMeters());
            }
            Point3 leadPos = savedLeadWorldPosition(topology);
            if (leadPos != null) {
                Optional<TrackNetwork.NearestEdge> nearest = network.findNearestEdge(leadPos, 4.0);
                if (nearest.isPresent()) {
                    return attachConsistToTrack(topology, effectiveDim, network,
                            nearest.get().edge(), nearest.get().arcOffsetMeters());
                }
            }
        }
        return attachConsistToTrack(topology, effectiveDim, null, null, 0.0);
    }

    /**
     * Splits live runtimes in place after {@link ConsistManager#splitConsistAfter} using
     * {@link VehicleRuntime#subsetPreservingPlacement}, keeping both halves at their exact track positions.
     */
    public void splitConsistRuntime(UUID headTrainId, ConsistTopology headTopo, ConsistTopology tailTopo) {
        Objects.requireNonNull(headTrainId, "headTrainId");
        Objects.requireNonNull(headTopo, "headTopo");
        Objects.requireNonNull(tailTopo, "tailTopo");

        Set<UUID> headIds = new HashSet<>(headTopo.orderedCarriages());
        Set<UUID> tailIds = new HashSet<>(tailTopo.orderedCarriages());
        ConsistState existingHead = runtimes.get(headTopo.trainId());
        ConsistState existingTail = runtimes.get(tailTopo.trainId());
        if (existingHead != null && existingTail != null
                && existingHead.currentPlacement.bodyPoses().keySet().equals(headIds)
                && existingTail.currentPlacement.bodyPoses().keySet().equals(tailIds)) {
            syncCarriageSpacesAndFrames(headTopo, existingHead);
            syncCarriageSpacesAndFrames(tailTopo, existingTail);
            return;
        }

        ConsistState prev = runtimes.get(headTrainId);
        if (prev == null) {
            ensureRuntimeAttached(headTopo, headTopo.dimensionId());
            ensureRuntimeAttached(tailTopo, tailTopo.dimensionId());
            return;
        }

        // Remove stale support frames for any dropped interior carriage (e.g. removeCarriageSplitting).
        for (UUID stale : prev.currentPlacement.bodyPoses().keySet()) {
            if (!headIds.contains(stale) && !tailIds.contains(stale)) {
                prevSupportFrames.remove(stale);
                currSupportFrames.remove(stale);
            }
        }

        ConsistStateCodec.TrackAnchor headAnchor = trackAnchorForCarriage(prev, headTopo.orderedCarriages().get(0)).orElse(null);
        ConsistStateCodec.TrackAnchor tailAnchor = trackAnchorForCarriage(prev, tailTopo.orderedCarriages().get(0)).orElse(null);
        try {
            // Sever any connection or approach crossing out of headIds or tailIds (split junction or
            // removed interior carriage) before subsetPreservingPlacement so live placement is preserved.
            for (CouplingConnection conn : prev.runtime.connections()) {
                UUID firstOwner = prev.runtime.owner(conn.first());
                UUID secondOwner = prev.runtime.owner(conn.second());
                boolean internalHead = headIds.contains(firstOwner) && headIds.contains(secondOwner);
                boolean internalTail = tailIds.contains(firstOwner) && tailIds.contains(secondOwner);
                if (!internalHead && !internalTail) {
                    prev.runtime.uncouple(conn.first());
                }
            }
            for (CouplingApproach approach : prev.runtime.approaches()) {
                UUID firstOwner = prev.runtime.owner(approach.first());
                UUID secondOwner = prev.runtime.owner(approach.second());
                boolean internalHead = headIds.contains(firstOwner) && headIds.contains(secondOwner);
                boolean internalTail = tailIds.contains(firstOwner) && tailIds.contains(secondOwner);
                if (!internalHead && !internalTail) {
                    prev.runtime.cancelCoupling(approach.first());
                }
            }
            VehicleRuntime headRt = prev.runtime.subsetPreservingPlacement(headIds);
            VehicleRuntime tailRt = prev.runtime.subsetPreservingPlacement(tailIds);
            ConsistState headState = new ConsistState(headTopo.trainId(), prev.dimensionId, headRt, prev.routeBinding, solvers);
            ConsistState tailState = new ConsistState(tailTopo.trainId(), prev.dimensionId, tailRt, prev.routeBinding, solvers);
            headState.metaRevision = prev.metaRevision + 1L;
            headState.routeRevision = prev.routeRevision;
            headState.lastOrderedCarriages = List.copyOf(headTopo.orderedCarriages());
            headState.lastReversed = List.copyOf(headTopo.reversed());
            headState.lastMetaDefinitions = headTopo.definitions();
            tailState.lastOrderedCarriages = List.copyOf(tailTopo.orderedCarriages());
            tailState.lastReversed = List.copyOf(tailTopo.reversed());
            tailState.lastMetaDefinitions = tailTopo.definitions();
            headState.solverId = prev.solverId;
            tailState.solverId = prev.solverId;
            runtimes.put(headTopo.trainId(), headState);
            runtimes.put(tailTopo.trainId(), tailState);
            syncCarriageSpacesAndFrames(headTopo, headState);
            syncCarriageSpacesAndFrames(tailTopo, tailState);
        } catch (RuntimeException ex) {
            TrackNetwork net = prev.routeBinding != null ? prev.routeBinding.network() : null;
            ConsistState headState = restoreConsistRuntime(headTopo, prev.dimensionId, net, headAnchor);
            ConsistState tailState = restoreConsistRuntime(tailTopo, prev.dimensionId, net, tailAnchor);
            headState.solverId = prev.solverId;
            tailState.solverId = prev.solverId;
        }
    }

    /**
     * Merges live runtimes in place after {@link ConsistManager#coupleConsists}, preserving {@code trainA}'s exact
     * track route and position instead of resetting to origin.
     */
    /**
     * Merges the two active consist runtimes onto a shared route domain and starts a manual shunting
     * approach at {@code approachSpeedMps} (typically {@code 0.5}), committing
     * {@link ConsistManager#coupleConsists} when the couplers engage.
     *
     * @return {@code false} when either consist lacks an active runtime; {@code true} once the
     *         approach (or immediate coupling when completion regions already overlap) is started
     */
    public boolean beginCouplingApproach(
            UUID trainA, UUID firstCarriage, UUID firstEndpoint,
            UUID trainB, UUID secondCarriage, UUID secondEndpoint,
            double approachSpeedMps) {
        Objects.requireNonNull(trainA, "trainA");
        Objects.requireNonNull(firstCarriage, "firstCarriage");
        Objects.requireNonNull(firstEndpoint, "firstEndpoint");
        Objects.requireNonNull(trainB, "trainB");
        Objects.requireNonNull(secondCarriage, "secondCarriage");
        Objects.requireNonNull(secondEndpoint, "secondEndpoint");
        if (!Double.isFinite(approachSpeedMps) || approachSpeedMps <= 0.0) {
            throw new IllegalArgumentException("Approach speed must be positive: " + approachSpeedMps);
        }
        if (trainA.equals(trainB)) {
            throw new IllegalArgumentException("Coupling requires two distinct consists");
        }
        ConsistState stateA = runtimes.get(trainA);
        ConsistState stateB = runtimes.get(trainB);
        ConsistTopology topoA = consists.consist(trainA).orElse(null);
        ConsistTopology topoB = consists.consist(trainB).orElse(null);
        if (stateA == null || stateB == null || topoA == null || topoB == null) {
            return false;
        }
        if (!stateA.dimensionId.equals(stateB.dimensionId)) {
            throw new IllegalArgumentException(
                    "Cannot couple consists in different dimensions: " + stateA.dimensionId + " vs " + stateB.dimensionId);
        }
        if (topoA.derailState().isDerailed() || topoB.derailState().isDerailed()) {
            throw new IllegalStateException("Cannot couple a derailed consist");
        }
        if (!topoA.containsCarriage(firstCarriage) || !topoB.containsCarriage(secondCarriage)) {
            throw new IllegalArgumentException("Coupler does not belong to the selected carriage");
        }
        ConsistEnd endA = consists.resolveCouplingEnd(trainA, firstCarriage, firstEndpoint)
                .orElseThrow(() -> new IllegalArgumentException("只能使用列车端部的空闲车钩进行挂接"));
        ConsistEnd endB = consists.resolveCouplingEnd(trainB, secondCarriage, secondEndpoint)
                .orElseThrow(() -> new IllegalArgumentException("只能使用列车端部的空闲车钩进行挂接"));

        reconcileCancelledApproaches();
        ActiveApproach autoA = findApproachForTrain(trainA);
        if (autoA != null && autoA.autoContact) {
            separateApproachRuntimes(autoA);
        }
        ActiveApproach autoB = findApproachForTrain(trainB);
        if (autoB != null && autoB.autoContact) {
            separateApproachRuntimes(autoB);
        }
        stateA = runtimes.get(trainA);
        stateB = runtimes.get(trainB);
        if (stateA == null || stateB == null) {
            return false;
        }
        if (findApproachForTrain(trainA) != null || findApproachForTrain(trainB) != null) {
            throw new IllegalStateException("A selected consist already has a coupling operation");
        }

        CouplingEndpoint firstHook = stateA.runtime.definition(firstCarriage).couplings().stream()
                .filter(e -> e.id().equals(firstEndpoint)).findFirst().orElse(null);
        CouplingEndpoint secondHook = stateB.runtime.definition(secondCarriage).couplings().stream()
                .filter(e -> e.id().equals(secondEndpoint)).findFirst().orElse(null);
        if (firstHook == null || secondHook == null) {
            throw new IllegalArgumentException("Coupler does not belong to the selected carriage");
        }
        CouplingRules.requireRigid(firstHook, secondHook);
        if (!firstHook.matches(secondHook) || !CouplingRules.canCouple(firstHook, secondHook)) {
            throw new IllegalArgumentException(
                    "车钩型号不匹配：" + firstHook.effectiveModel() + " / " + secondHook.effectiveModel());
        }

        VehicleRuntime.Checkpoint firstCp = stateA.runtime.definitions().size() == topoA.orderedCarriages().size()
                ? stateA.runtime.checkpoint()
                : stateA.runtime.subset(Set.copyOf(topoA.orderedCarriages())).checkpoint();
        VehicleRuntime.Checkpoint secondCp = stateB.runtime.definitions().size() == topoB.orderedCarriages().size()
                ? stateB.runtime.checkpoint()
                : stateB.runtime.subset(Set.copyOf(topoB.orderedCarriages())).checkpoint();

        MergeDomain domain = resolveMergeDomain(stateA, topoA, firstCarriage, stateB, topoB, secondCarriage);
        VehicleRuntime combined = VehicleRuntime.merge(
                domain.targetPath, firstCp, domain.firstOffset, secondCp, domain.secondOffset, domain.reverseSecond);
        combined.dynamicsMultipliers(accelerationMultiplier, brakingMultiplier);
        // Validate and initiate coupling on the detached merged runtime before consuming live state.
        combined.beginCoupling(firstEndpoint, secondEndpoint, approachSpeedMps);

        ActiveApproach approach = new ActiveApproach(
                trainA, endA, firstEndpoint, trainB, endB, secondEndpoint, domain.reverseSecond, false);
        if (endpointsConnected(combined, firstEndpoint, secondEndpoint)) {
            ConsistTopology merged = commitApproachCompletion(approach, combined, domain.targetBinding);
            stateA.currentPlacement = combined.placement();
            stateA.previousPlacement = stateA.currentPlacement;
            double speed = combined.speed(merged.frontCarriageId());
            stateA.lastSpeedMps = speed;
            stateA.hitTrackEnd = false;
            ConsistTopology updated = consists.updateMotionState(
                    merged.trainId(), speed, combined.brakingMultiplier(), merged.derailState());
            syncCarriageSpacesAndFrames(updated, stateA);
            return true;
        }

        stateA.runtime = combined;
        stateA.setRouteBinding(domain.targetBinding);
        stateA.currentPlacement = combined.placement();
        stateA.previousPlacement = stateA.currentPlacement;
        stateA.lastOrderedCarriages = List.copyOf(topoA.orderedCarriages());
        stateA.lastReversed = List.copyOf(topoA.reversed());
        stateA.lastMetaDefinitions = topoA.definitions();

        stateB.runtime = combined;
        stateB.setRouteBinding(domain.targetBinding);
        stateB.currentPlacement = combined.placement();
        stateB.previousPlacement = stateB.currentPlacement;
        stateB.lastOrderedCarriages = List.copyOf(topoB.orderedCarriages());
        stateB.lastReversed = List.copyOf(topoB.reversed());
        stateB.lastMetaDefinitions = topoB.definitions();
        if (domain.reverseSecond) {
            stateB.metaRevision++;
        }

        activeApproaches.add(approach);
        syncCarriageSpacesAndFrames(topoA, stateA);
        syncCarriageSpacesAndFrames(topoB, stateB);
        return true;
    }

    /** Cancels an active manual coupling approach involving {@code endpointId} and separates the runtimes. */
    public boolean cancelCouplingApproach(UUID trainId, UUID endpointId) {
        if (trainId == null || endpointId == null) return false;
        ActiveApproach active = findApproachByEndpoint(trainId, endpointId);
        if (active != null) {
            separateApproachRuntimes(active);
            return true;
        }
        ConsistState st = runtimes.get(trainId);
        if (st == null) return false;
        boolean approaching = false;
        for (VehicleRuntime.CouplingState cs : st.runtime.couplingStates()) {
            if (!cs.connected() && (cs.first().equals(endpointId) || cs.second().equals(endpointId))) {
                approaching = true;
                break;
            }
        }
        if (!approaching) return false;
        st.runtime.cancelCoupling(endpointId);
        return true;
    }

    private ActiveApproach findApproachForTrain(UUID trainId) {
        for (ActiveApproach aa : activeApproaches) {
            if (aa.trainA.equals(trainId) || aa.trainB.equals(trainId)) {
                return aa;
            }
        }
        return null;
    }

    private ActiveApproach findApproachByEndpoint(UUID trainId, UUID endpointId) {
        for (ActiveApproach aa : activeApproaches) {
            if ((aa.trainA.equals(trainId) || aa.trainB.equals(trainId))
                    && (aa.firstEndpoint.equals(endpointId) || aa.secondEndpoint.equals(endpointId))) {
                return aa;
            }
        }
        return null;
    }

    private static boolean endpointsConnected(VehicleRuntime runtime, UUID firstEndpoint, UUID secondEndpoint) {
        return Objects.equals(runtime.couplingPartner(firstEndpoint), secondEndpoint);
    }

    private static boolean isApproachStillPending(VehicleRuntime runtime, ActiveApproach aa) {
        for (CouplingApproach a : runtime.approaches()) {
            if ((a.first().equals(aa.firstEndpoint) && a.second().equals(aa.secondEndpoint))
                    || (a.first().equals(aa.secondEndpoint) && a.second().equals(aa.firstEndpoint))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isApproachStillActive(VehicleRuntime runtime, ActiveApproach aa, double dtSeconds) {
        if (!aa.autoContact) {
            return isApproachStillPending(runtime, aa);
        }
        return isAutoContactStillValid(runtime, aa, dtSeconds);
    }

    private static boolean isAutoContactStillValid(VehicleRuntime runtime, ActiveApproach aa, double dtSeconds) {
        EndpointPose pose1 = runtime.placement().endpointPoses().get(aa.firstEndpoint);
        EndpointPose pose2 = runtime.placement().endpointPoses().get(aa.secondEndpoint);
        if (pose1 == null || pose2 == null) return false;

        UUID owner1;
        UUID owner2;
        try {
            owner1 = runtime.owner(aa.firstEndpoint);
            owner2 = runtime.owner(aa.secondEndpoint);
        } catch (IllegalArgumentException missing) {
            return false;
        }
        if (runtime.connected(owner1, owner2)) return false;

        CarriageDefinition def1 = runtime.definition(owner1);
        CarriageDefinition def2 = runtime.definition(owner2);
        CouplingEndpoint e1 = findEndpoint(def1, aa.firstEndpoint);
        CouplingEndpoint e2 = findEndpoint(def2, aa.secondEndpoint);
        if (e1 == null || e2 == null
                || !CouplingRules.canCouple(e1, e2)
                || !e1.matches(e2)
                || !runtime.couplingAvailable(e1)
                || !runtime.couplingAvailable(e2)
                || !areOpposingFacing(e1, e2)) {
            return false;
        }

        BodyPose body1 = runtime.placement().bodyPoses().get(owner1);
        BogeyPosition ref1 = runtime.placement().bogeyPositions().get(def1.referenceBogey().id());
        BogeyPosition ref2 = runtime.placement().bogeyPositions().get(def2.referenceBogey().id());
        if (body1 == null || ref1 == null || ref2 == null) return false;

        TrackGeometry.Vector facing1 = body1.rotate(e1.rotated(new Point3(0.0, 0.0, -1.0)));
        TrackGeometry.Vector gap = pose2.complete().subtract(pose1.complete());
        double signedGap = gap.dot(facing1);
        if (signedGap < -AUTO_CONTACT_OVERSHOOT_MARGIN_M) {
            return false;
        }

        double speed1 = runtime.speed(owner1);
        double speed2 = runtime.speed(owner2);
        TrackGeometry.Vector vel1 = ref1.track().tangent().scale(speed1);
        TrackGeometry.Vector vel2 = ref2.track().tangent().scale(speed2);
        double closing = vel1.subtract(vel2).dot(facing1);

        double safeDt = (Double.isFinite(dtSeconds) && dtSeconds > 0.0)
                ? dtSeconds : VehicleContactPreparation.TICK_SECONDS;
        double travel = (Math.abs(speed1) + Math.abs(speed2)) * safeDt;
        double distSq = gap.dot(gap);
        double maxDist = travel + AUTO_CONTACT_SEPARATION_MARGIN_M;
        if (distSq > maxDist * maxDist) {
            return false;
        }
        if (closing < -1e-4) {
            double retreatDist = travel + AUTO_CONTACT_RETREATING_MARGIN_M;
            if (distSq > retreatDist * retreatDist) {
                return false;
            }
        }
        return true;
    }

    private static CouplingEndpoint findEndpoint(CarriageDefinition def, UUID endpointId) {
        if (def == null || endpointId == null) return null;
        for (CouplingEndpoint ep : def.couplings()) {
            if (ep.id().equals(endpointId)) return ep;
        }
        return null;
    }

    private static boolean areOpposingFacing(CouplingEndpoint a, CouplingEndpoint b) {
        return (a.facing() == CouplingFacing.NORTH && b.facing() == CouplingFacing.SOUTH)
                || (a.facing() == CouplingFacing.SOUTH && b.facing() == CouplingFacing.NORTH);
    }

    private void prepareAutomaticContactApproaches(List<VehicleContactPreparation.ContactCandidate> candidates) {
        if (candidates == null || candidates.isEmpty()) return;
        for (VehicleContactPreparation.ContactCandidate candidate : candidates) {
            UUID trainA = candidate.first().trainId();
            UUID trainB = candidate.second().trainId();
            if (trainA.equals(trainB)) continue;
            if (findApproachForTrain(trainA) != null || findApproachForTrain(trainB) != null) continue;

            ConsistState stateA = runtimes.get(trainA);
            ConsistState stateB = runtimes.get(trainB);
            ConsistTopology topoA = consists.consist(trainA).orElse(null);
            ConsistTopology topoB = consists.consist(trainB).orElse(null);
            if (stateA == null || stateB == null || topoA == null || topoB == null) continue;
            if (stateA.runtime == stateB.runtime) continue;
            if (!stateA.dimensionId.equals(stateB.dimensionId)) continue;
            if (topoA.derailState().isDerailed() || topoB.derailState().isDerailed()) continue;

            UUID firstCar = candidate.first().carriageId();
            UUID firstEp = candidate.first().endpointId();
            UUID secondCar = candidate.second().carriageId();
            UUID secondEp = candidate.second().endpointId();
            if (!topoA.containsCarriage(firstCar) || !topoB.containsCarriage(secondCar)) continue;

            ConsistEnd endA = consists.resolveCouplingEnd(trainA, firstCar, firstEp).orElse(null);
            ConsistEnd endB = consists.resolveCouplingEnd(trainB, secondCar, secondEp).orElse(null);
            if (endA == null || endB == null) continue;

            CouplingEndpoint firstHook = findEndpoint(stateA.runtime.definition(firstCar), firstEp);
            CouplingEndpoint secondHook = findEndpoint(stateB.runtime.definition(secondCar), secondEp);
            if (firstHook == null || secondHook == null) continue;
            if (!CouplingRules.canCouple(firstHook, secondHook) || !firstHook.matches(secondHook)) continue;
            if (!stateA.runtime.couplingAvailable(firstHook) || !stateB.runtime.couplingAvailable(secondHook)) continue;

            try {
                VehicleRuntime.Checkpoint firstCp = stateA.runtime.definitions().size() == topoA.orderedCarriages().size()
                        ? stateA.runtime.checkpoint()
                        : stateA.runtime.subset(Set.copyOf(topoA.orderedCarriages())).checkpoint();
                VehicleRuntime.Checkpoint secondCp = stateB.runtime.definitions().size() == topoB.orderedCarriages().size()
                        ? stateB.runtime.checkpoint()
                        : stateB.runtime.subset(Set.copyOf(topoB.orderedCarriages())).checkpoint();

                MergeDomain domain = resolveMergeDomain(stateA, topoA, firstCar, stateB, topoB, secondCar);
                VehicleRuntime combined = VehicleRuntime.merge(
                        domain.targetPath, firstCp, domain.firstOffset, secondCp, domain.secondOffset, domain.reverseSecond);
                combined.dynamicsMultipliers(accelerationMultiplier, brakingMultiplier);

                CouplingEndpoint mergedFirst = findEndpoint(combined.definition(firstCar), firstEp);
                CouplingEndpoint mergedSecond = findEndpoint(combined.definition(secondCar), secondEp);
                if (mergedFirst == null || mergedSecond == null || !areOpposingFacing(mergedFirst, mergedSecond)) {
                    continue;
                }
                // Automatic contact shares a route domain with ZERO artificial attraction and allows
                // uncoupled carbodies to pass through freely until physical coupler contact engages.
                combined.collisionEnabled(false);

                ActiveApproach approach = new ActiveApproach(
                        trainA, endA, firstEp, trainB, endB, secondEp, domain.reverseSecond, true);

                stateA.runtime = combined;
                stateA.setRouteBinding(domain.targetBinding);
                stateA.currentPlacement = combined.placement();
                stateA.previousPlacement = stateA.currentPlacement;
                stateA.lastOrderedCarriages = List.copyOf(topoA.orderedCarriages());
                stateA.lastReversed = List.copyOf(topoA.reversed());
                stateA.lastMetaDefinitions = topoA.definitions();

                stateB.runtime = combined;
                stateB.setRouteBinding(domain.targetBinding);
                stateB.currentPlacement = combined.placement();
                stateB.previousPlacement = stateB.currentPlacement;
                stateB.lastOrderedCarriages = List.copyOf(topoB.orderedCarriages());
                stateB.lastReversed = List.copyOf(topoB.reversed());
                stateB.lastMetaDefinitions = topoB.definitions();
                if (domain.reverseSecond) {
                    stateB.metaRevision++;
                }

                activeApproaches.add(approach);
                syncCarriageSpacesAndFrames(topoA, stateA);
                syncCarriageSpacesAndFrames(topoB, stateB);
            } catch (IllegalArgumentException | IllegalStateException | UnsupportedOperationException invalidRoute) {
                // Nearby, parallel, or crossing tracks need not share one common directed route.
            }
        }
    }

    private ActiveApproach resolveConnectedApproach(
            VehicleRuntime combined, ActiveApproach aa, ConsistTopology topoA, ConsistTopology topoB) {
        if (endpointsConnected(combined, aa.firstEndpoint, aa.secondEndpoint)) {
            return aa;
        }
        if (!aa.autoContact) {
            return null;
        }
        for (CouplingConnection conn : combined.connections()) {
            UUID o1 = combined.owner(conn.first());
            UUID o2 = combined.owner(conn.second());
            UUID carA;
            UUID epA;
            UUID carB;
            UUID epB;
            if (topoA.containsCarriage(o1) && topoB.containsCarriage(o2)) {
                carA = o1; epA = conn.first();
                carB = o2; epB = conn.second();
            } else if (topoA.containsCarriage(o2) && topoB.containsCarriage(o1)) {
                carA = o2; epA = conn.second();
                carB = o1; epB = conn.first();
            } else {
                continue;
            }
            ConsistEnd endA = consists.resolveCouplingEnd(aa.trainA, carA, epA).orElse(aa.endA);
            ConsistEnd endB = consists.resolveCouplingEnd(aa.trainB, carB, epB).orElse(aa.endB);
            return new ActiveApproach(aa.trainA, endA, epA, aa.trainB, endB, epB, aa.reverseSecond, true);
        }
        return null;
    }

    private void reconcileCancelledApproaches() {
        if (activeApproaches.isEmpty()) return;
        for (ActiveApproach aa : List.copyOf(activeApproaches)) {
            ConsistState stateA = runtimes.get(aa.trainA);
            ConsistState stateB = runtimes.get(aa.trainB);
            if (stateA == null || stateB == null || stateA.runtime != stateB.runtime) {
                activeApproaches.remove(aa);
                continue;
            }
            VehicleRuntime combined = stateA.runtime;
            if (!isApproachStillActive(combined, aa, VehicleContactPreparation.TICK_SECONDS)
                    && !endpointsConnected(combined, aa.firstEndpoint, aa.secondEndpoint)) {
                separateApproachRuntimes(aa);
            }
        }
    }

    private void reconcileActiveApproachesBeforeTick() {
        reconcileCancelledApproaches();
        if (activeApproaches.isEmpty()) return;
        for (ActiveApproach aa : List.copyOf(activeApproaches)) {
            ConsistState stateA = runtimes.get(aa.trainA);
            ConsistState stateB = runtimes.get(aa.trainB);
            ConsistTopology topoA = consists.consist(aa.trainA).orElse(null);
            ConsistTopology topoB = consists.consist(aa.trainB).orElse(null);
            if (stateA == null || stateB == null || topoA == null || topoB == null
                    || stateA.runtime != stateB.runtime) {
                activeApproaches.remove(aa);
                continue;
            }
            if (topoA.derailState().isDerailed() || topoB.derailState().isDerailed()) {
                separateApproachRuntimes(aa);
                continue;
            }
            VehicleRuntime combined = stateA.runtime;
            if (endpointsConnected(combined, aa.firstEndpoint, aa.secondEndpoint)) {
                ConsistTopology merged = commitApproachCompletion(aa, combined, stateA.routeBinding);
                stateA.currentPlacement = combined.placement();
                stateA.previousPlacement = stateA.currentPlacement;
                double speed = combined.speed(merged.frontCarriageId());
                stateA.lastSpeedMps = speed;
                stateA.hitTrackEnd = false;
                ConsistTopology updated = consists.updateMotionState(
                        merged.trainId(), speed, combined.brakingMultiplier(), merged.derailState());
                syncCarriageSpacesAndFrames(updated, stateA);
            }
        }
    }

    private ConsistTopology commitApproachCompletion(
            ActiveApproach aa, VehicleRuntime combined, RouteBinding targetBinding) {
        activeApproaches.removeIf(existing -> existing.trainA.equals(aa.trainA) && existing.trainB.equals(aa.trainB));
        combined.collisionEnabled(true);
        List<VehicleRuntime.CouplingControlReset> resets = combined.drainCouplingControlResets();
        ConsistState stateA = runtimes.get(aa.trainA);
        ConsistState stateB = runtimes.remove(aa.trainB);
        ConsistTopology merged;
        committingApproach = true;
        try {
            merged = consists.coupleConsists(
                    aa.trainA, aa.endA, aa.trainB, aa.endB,
                    new CouplingConnection(aa.firstEndpoint, aa.secondEndpoint));
        } catch (RuntimeException ex) {
            if (stateB != null) runtimes.put(aa.trainB, stateB);
            throw ex;
        } finally {
            committingApproach = false;
        }
        if (stateA != null) {
            stateA.runtime = combined;
            stateA.setRouteBinding(targetBinding);
            stateA.syncMetaSnapshot(merged);
        }
        if (!resets.isEmpty()) {
            double maxBrake = 0.0;
            for (var reset : resets) {
                maxBrake = Math.max(maxBrake, reset.brake());
            }
            consists.setCommand(merged.trainId(), new TrainCommand(0.0, maxBrake));
            pendingCouplingCabResets.merge(merged.trainId(), maxBrake, Math::max);
        } else {
            pendingCouplingCabResets.merge(merged.trainId(), 0.0, Math::max);
        }
        return merged;
    }

    private void separateApproachRuntimes(ActiveApproach aa) {
        if (!activeApproaches.contains(aa)) return;
        ConsistState stateA = runtimes.get(aa.trainA);
        ConsistState stateB = runtimes.get(aa.trainB);
        VehicleRuntime combined = stateA != null ? stateA.runtime : (stateB != null ? stateB.runtime : null);
        if (combined == null) {
            activeApproaches.remove(aa);
            return;
        }
        if (!aa.autoContact && isApproachStillPending(combined, aa)) {
            combined.cancelCoupling(aa.firstEndpoint);
        }

        ConsistTopology topoB = consists.consist(aa.trainB).orElse(null);
        Set<UUID> carsB = topoB != null ? Set.copyOf(topoB.orderedCarriages()) : Set.of();
        boolean hasAllCarsB = stateB != null && topoB != null
                && combined.placement().bodyPoses().keySet().containsAll(carsB);
        ConsistStateCodec.TrackAnchor anchorB = null;
        TrackNetwork netB = null;
        boolean reverseFallbackSynced = false;
        if (hasAllCarsB && aa.reverseSecond) {
            anchorB = topoB.orderedCarriages().isEmpty()
                    ? null
                    : trackAnchorForCarriage(stateB, topoB.orderedCarriages().get(0)).orElse(null);
            netB = stateB.routeBinding != null ? stateB.routeBinding.network() : null;
            if (anchorB == null || netB == null || !netB.hasEdge(anchorB.edgeId())) {
                // Sync topoB while aa is still active so reverseSecond un-flips combined poses
                // before activeApproaches.remove(aa) and restoreConsistRuntime(..., null).
                syncCarriageSpacesAndFrames(topoB, stateB);
                reverseFallbackSynced = true;
            }
        }

        activeApproaches.remove(aa);

        ConsistTopology topoA = consists.consist(aa.trainA).orElse(null);
        if (stateA != null && topoA != null) {
            Set<UUID> carsA = Set.copyOf(topoA.orderedCarriages());
            if (combined.placement().bodyPoses().keySet().containsAll(carsA)) {
                VehicleRuntime rtA = combined.subsetPreservingPlacement(carsA);
                rtA.collisionEnabled(true);
                stateA.runtime = rtA;
                stateA.currentPlacement = rtA.placement();
                stateA.previousPlacement = stateA.currentPlacement;
                syncCarriageSpacesAndFrames(topoA, stateA);
            }
        }

        if (hasAllCarsB) {
            if (!aa.reverseSecond) {
                VehicleRuntime rtB = combined.subsetPreservingPlacement(carsB);
                rtB.collisionEnabled(true);
                stateB.runtime = rtB;
                stateB.currentPlacement = rtB.placement();
                stateB.previousPlacement = stateB.currentPlacement;
                syncCarriageSpacesAndFrames(topoB, stateB);
            } else if (!reverseFallbackSynced && anchorB != null && netB != null && netB.hasEdge(anchorB.edgeId())) {
                double edgeLen = netB.arcLength(anchorB.edgeId()).length();
                double flippedOffset = Math.max(0.0, Math.min(edgeLen, edgeLen - anchorB.arcOffsetMeters()));
                ConsistStateCodec.TrackAnchor flippedAnchor = new ConsistStateCodec.TrackAnchor(
                        anchorB.dimensionId(), anchorB.edgeId(), !anchorB.backward(), flippedOffset);
                ConsistState restoredB = restoreConsistRuntime(topoB, stateB.dimensionId, netB, flippedAnchor);
                restoredB.solverId = stateB.solverId;
                if (!topoB.orderedCarriages().isEmpty()) {
                    UUID leadCarB = topoB.orderedCarriages().get(0);
                    double speedB = normalizeZero(-combined.speed(leadCarB));
                    restoredB.runtime.speedForConsist(leadCarB, speedB);
                }
            } else {
                ConsistState restoredB = restoreConsistRuntime(topoB, stateB.dimensionId, netB, null);
                restoredB.solverId = stateB.solverId;
                if (!topoB.orderedCarriages().isEmpty()) {
                    UUID leadCarB = topoB.orderedCarriages().get(0);
                    double speedB = normalizeZero(-combined.speed(leadCarB));
                    restoredB.runtime.speedForConsist(leadCarB, speedB);
                }
            }
        }
    }

    private MergeDomain resolveMergeDomain(
            ConsistState stateA, ConsistTopology topoA, UUID firstCarriage,
            ConsistState stateB, ConsistTopology topoB, UUID secondCarriage) {
        BogeyDefinition refBogeyA = stateA.runtime.definition(firstCarriage).referenceBogey();
        BogeyPosition refPosA = stateA.runtime.placement().bogeyPositions().get(refBogeyA.id());
        BogeyDefinition refBogeyB = stateB.runtime.definition(secondCarriage).referenceBogey();
        BogeyPosition refPosB = stateB.runtime.placement().bogeyPositions().get(refBogeyB.id());
        if (refPosA == null || refPosB == null) {
            throw new IllegalStateException("Missing bogey placement for coupling approach");
        }

        RouteBinding bindA = stateA.routeBinding;
        RouteBinding bindB = stateB.routeBinding;
        if (bindA != null && bindB != null) {
            if (bindA.network() == null || bindB.network() == null || bindA.network() != bindB.network()) {
                throw new IllegalStateException("两车不在同一轨道网络上");
            }
            TrackNetwork net = bindA.network();
            RouteBinding.EdgePosition epA = bindA.locateEdge(refPosA.distance());
            RouteBinding.EdgePosition epB = bindB.locateEdge(refPosB.distance());

            Set<Long> neededEdges = new HashSet<>();
            for (UUID cid : topoA.orderedCarriages()) {
                for (BogeyDefinition bd : stateA.runtime.definition(cid).bogeys()) {
                    BogeyPosition bp = stateA.runtime.placement().bogeyPositions().get(bd.id());
                    if (bp != null) neededEdges.add(bindA.locateEdge(bp.distance()).edgeId());
                }
            }
            for (UUID cid : topoB.orderedCarriages()) {
                for (BogeyDefinition bd : stateB.runtime.definition(cid).bogeys()) {
                    BogeyPosition bp = stateB.runtime.placement().bogeyPositions().get(bd.id());
                    if (bp != null) neededEdges.add(bindB.locateEdge(bp.distance()).edgeId());
                }
            }

            RouteBinding targetBinding = null;
            if (bindingCoversAllEdges(bindA, neededEdges)) {
                targetBinding = bindA;
            } else {
                double arcLenA = net.arcLength(epA.edgeId()).length();
                double travA = epA.direction() == Direction.FORWARD
                        ? epA.edgeArcLengthM()
                        : Math.max(0.0, arcLenA - epA.edgeArcLengthM());
                TrackNetwork.ConnectedRoute fromA = net.buildConnectedRoute(
                        new DirectedEdge(epA.edgeId(), epA.direction()),
                        travA, INITIAL_ROUTE_LOOKAHEAD_M, INITIAL_ROUTE_LOOKAHEAD_M);
                RouteBinding candA = new RouteBinding(bindA.dimensionId(), fromA.route(), fromA.edges(), net);
                if (bindingCoversAllEdges(candA, neededEdges)) {
                    targetBinding = candA;
                } else {
                    double arcLenB = net.arcLength(epB.edgeId()).length();
                    double travB = epB.direction() == Direction.FORWARD
                            ? epB.edgeArcLengthM()
                            : Math.max(0.0, arcLenB - epB.edgeArcLengthM());
                    TrackNetwork.ConnectedRoute fromB = net.buildConnectedRoute(
                            new DirectedEdge(epB.edgeId(), epB.direction()),
                            travB, INITIAL_ROUTE_LOOKAHEAD_M, INITIAL_ROUTE_LOOKAHEAD_M);
                    RouteBinding candB = new RouteBinding(bindA.dimensionId(), fromB.route(), fromB.edges(), net);
                    if (bindingCoversAllEdges(candB, neededEdges)) {
                        DirectedEdge edgeAInB = findEdgeInBinding(candB, epA.edgeId());
                        if (edgeAInB != null && edgeAInB.direction() == epA.direction()) {
                            targetBinding = candB;
                        } else {
                            TrackNetwork.ConnectedRoute fromBRev = net.buildConnectedRoute(
                                    new DirectedEdge(epB.edgeId(), epB.direction().opposite()),
                                    Math.max(0.0, arcLenB - travB),
                                    INITIAL_ROUTE_LOOKAHEAD_M, INITIAL_ROUTE_LOOKAHEAD_M);
                            RouteBinding candBRev = new RouteBinding(
                                    bindA.dimensionId(), fromBRev.route(), fromBRev.edges(), net);
                            if (bindingCoversAllEdges(candBRev, neededEdges)) {
                                targetBinding = candBRev;
                            }
                        }
                    }
                }
            }
            if (targetBinding == null) {
                throw new IllegalStateException("两车不在同一连通轨道路径上");
            }
            DirectedEdge targetEdgeA = findEdgeInBinding(targetBinding, epA.edgeId());
            DirectedEdge targetEdgeB = findEdgeInBinding(targetBinding, epB.edgeId());
            if (targetEdgeA == null || targetEdgeB == null || targetEdgeA.direction() != epA.direction()) {
                throw new IllegalStateException("两车不在同一连通轨道路径上");
            }
            double firstOffset = distanceOnBinding(targetBinding, epA) - refPosA.distance();
            double distBOnTarget = distanceOnBinding(targetBinding, epB);
            boolean reverseSecond = targetEdgeB.direction() != epB.direction();
            double secondOffset = reverseSecond
                    ? (distBOnTarget + refPosB.distance())
                    : (distBOnTarget - refPosB.distance());
            return new MergeDomain(targetBinding.route(), targetBinding, firstOffset, secondOffset, reverseSecond);
        }

        if (bindA != null || bindB != null) {
            throw new IllegalStateException("两车不在同一连通轨道路径上");
        }

        TrackPath targetPath = stateA.runtime.path();
        TrackGeometry.Sample sampleA = targetPath.sample(refPosA.distance());
        TrackGeometry.Sample sampleB = stateB.runtime.path().sample(refPosB.distance());
        TrackGeometry.Vector tA = sampleA.tangent();
        TrackGeometry.Vector tB = sampleB.tangent();
        double dot = tA.dot(tB);
        if (Math.abs(dot) < 0.99) {
            throw new IllegalStateException("两车不在同一连通轨道路径上");
        }
        boolean reverseSecond = dot < 0.0;
        double proj = sampleB.position().subtract(sampleA.position()).dot(tA);
        double distBOnTarget = refPosA.distance() + proj;
        double secondOffset = reverseSecond
                ? (distBOnTarget + refPosB.distance())
                : (distBOnTarget - refPosB.distance());
        return new MergeDomain(targetPath, null, 0.0, secondOffset, reverseSecond);
    }

    private static boolean bindingCoversAllEdges(RouteBinding binding, Set<Long> neededEdges) {
        if (neededEdges.isEmpty()) return true;
        Set<Long> covered = new HashSet<>(binding.edges().size() * 2);
        for (DirectedEdge de : binding.edges()) {
            covered.add(de.edgeId());
        }
        return covered.containsAll(neededEdges);
    }

    private static DirectedEdge findEdgeInBinding(RouteBinding binding, long edgeId) {
        for (DirectedEdge de : binding.edges()) {
            if (de.edgeId() == edgeId) return de;
        }
        return null;
    }

    private static double distanceOnBinding(RouteBinding binding, RouteBinding.EdgePosition ep) {
        List<DirectedEdge> edges = binding.edges();
        TrackRoute route = binding.route();
        for (int i = 0; i < edges.size(); i++) {
            DirectedEdge de = edges.get(i);
            if (de.edgeId() == ep.edgeId()) {
                double segStart = route.segmentStart(i);
                double segLen = route.segmentLength(i);
                return de.direction() == Direction.FORWARD
                        ? segStart + ep.edgeArcLengthM()
                        : segStart + (segLen - ep.edgeArcLengthM());
            }
        }
        throw new IllegalStateException("两车不在同一连通轨道路径上");
    }

    public void coupleConsistsRuntime(UUID trainA, ConsistTopology mergedTopo, TrackNetwork fallbackNetwork, String fallbackDim) {
        if (mergedTopo != null) {
            pendingCouplingCabResets.merge(mergedTopo.trainId(), 0.0, Math::max);
        }
        ConsistState stateA = runtimes.get(trainA);
        if (stateA != null && stateA.routeBinding != null && stateA.routeBinding.network() != null) {
            Optional<ConsistStateCodec.TrackAnchor> anchor = currentTrackAnchor(trainA);
            if (anchor.isPresent()) {
                restoreConsistRuntime(mergedTopo, stateA.dimensionId, stateA.routeBinding.network(), anchor.get());
                return;
            }
        }
        restoreConsistRuntime(mergedTopo, stateA != null ? stateA.dimensionId : fallbackDim, fallbackNetwork, null);
    }

    /**
     * Read-only query returning the lead bogey's exact Z1 {@link RouteBinding.EdgePosition}
     * ({@code edgeId}, edge-local {@code edgeArcLengthM}, and travel {@code direction}) for L1
     * network maps and {@code OccupancyReporter}.
     */
    public Optional<RouteBinding.EdgePosition> leadBogeyCursor(UUID trainId) {
        if (trainId == null) return Optional.empty();
        ConsistState state = runtimes.get(trainId);
        if (state == null || state.routeBinding == null) return Optional.empty();
        ConsistTopology topo = consists.consist(trainId).orElse(null);
        if (topo == null || topo.orderedCarriages().isEmpty()) return Optional.empty();
        UUID leadCar = topo.orderedCarriages().get(0);
        CarriageDefinition def = state.currentPlacement.bodyPoses().containsKey(leadCar)
                ? state.runtime.definition(leadCar)
                : topo.definitions().get(leadCar);
        if (def == null || def.bogeys().isEmpty()) return Optional.empty();

        ActiveApproach active = findApproachForTrain(trainId);
        boolean reversedInSharedDomain = active != null && active.reverseSecond && active.trainB.equals(trainId);

        BogeyPosition leadBogey = null;
        for (BogeyDefinition bd : def.bogeys()) {
            BogeyPosition bp = state.currentPlacement.bogeyPositions().get(bd.id());
            if (bp == null) continue;
            if (leadBogey == null
                    || (!reversedInSharedDomain && bp.distance() > leadBogey.distance())
                    || (reversedInSharedDomain && bp.distance() < leadBogey.distance())) {
                leadBogey = bp;
            }
        }
        if (leadBogey == null) return Optional.empty();
        RouteBinding.EdgePosition ep = state.routeBinding.locateEdge(leadBogey.distance());
        if (reversedInSharedDomain) {
            return Optional.of(new RouteBinding.EdgePosition(
                    ep.edgeId(), ep.edgeArcLengthM(), ep.direction().opposite()));
        }
        return Optional.of(ep);
    }

    /** Returns the current Z1 track anchor of {@code trainId}'s lead carriage reference bogey for world SavedData. */
    public Optional<ConsistStateCodec.TrackAnchor> currentTrackAnchor(UUID trainId) {
        ConsistState state = runtimes.get(trainId);
        if (state == null || state.routeBinding == null) return Optional.empty();
        Optional<ConsistTopology> topoOpt = consists.consist(trainId);
        if (topoOpt.isEmpty() || topoOpt.get().orderedCarriages().isEmpty()) return Optional.empty();
        UUID leadCar = topoOpt.get().orderedCarriages().get(0);
        Optional<ConsistStateCodec.TrackAnchor> direct = trackAnchorForCarriage(state, leadCar);
        if (direct.isPresent()) return direct;
        CarriageDefinition rawDef = topoOpt.get().definitions().get(leadCar);
        if (rawDef == null || rawDef.bogeys().isEmpty()) return Optional.empty();
        CarriageDefinition def = isEffectiveCarriageReversed(topoOpt.get(), leadCar) ? reversedForRuntime(rawDef) : rawDef;
        return trackAnchorFromDefinition(state, def);
    }

    private static Optional<ConsistStateCodec.TrackAnchor> trackAnchorForCarriage(ConsistState state, UUID carriageId) {
        if (state == null || state.routeBinding == null || carriageId == null) return Optional.empty();
        if (!state.currentPlacement.bodyPoses().containsKey(carriageId)) return Optional.empty();
        CarriageDefinition runtimeDef = state.runtime.definition(carriageId);
        return trackAnchorFromDefinition(state, runtimeDef);
    }

    private static Optional<ConsistStateCodec.TrackAnchor> trackAnchorFromDefinition(ConsistState state, CarriageDefinition def) {
        if (def == null || def.bogeys().isEmpty()) return Optional.empty();
        BogeyDefinition refBogey = def.referenceBogey();
        BogeyPosition bp = state.currentPlacement.bogeyPositions().get(refBogey.id());
        if (bp == null) return Optional.empty();
        double centerDist = bp.distance() - (refBogey.offset() + refBogey.mount().trackPivot().z());
        TrackRoute route = state.routeBinding.route();
        double minD = route.minimumDistance();
        double maxD = route.maximumDistance();
        if (Double.isFinite(minD) && Double.isFinite(maxD)) {
            centerDist = Math.max(minD, Math.min(maxD, centerDist));
        }
        // Store traversal-direction localOffset along the directed edge, matching
        // TrackNetwork.NearestEdge / buildConnectedRoute / restoreConsistRuntime on both FORWARD & BACKWARD edges.
        TrackRoute.Location loc = route.locate(centerDist);
        int segIdx = loc.segmentIndex();
        DirectedEdge directed = state.routeBinding.edges().get(segIdx);
        double segLen = route.segmentLength(segIdx);
        double segStart = route.segmentStart(segIdx);
        double traversalOffset = Math.max(0.0, Math.min(segLen, centerDist - segStart));
        return Optional.of(new ConsistStateCodec.TrackAnchor(
                state.dimensionId, directed.edgeId(), directed.direction() == Direction.BACKWARD, traversalOffset));
    }

    /** Ensures any consist has a live runtime attached (preserving saved world position if unanchored). */
    public void ensureRuntimeAttached(ConsistTopology topology, String dimensionId) {
        if (runtimes.containsKey(topology.trainId())) return;
        restoreConsistRuntime(topology, dimensionId, null, null);
    }

    private VehicleRuntime buildRuntimeOnPath(ConsistTopology topology, TrackPath path, double anchorDist) {
        VehicleRuntime runtime = new VehicleRuntime(path);
        double minD = path.minimumDistance();
        double maxD = path.maximumDistance();
        double span = maxD - minD;

        // Build runtime-oriented CarriageDefinitions so carriages flagged reversed in topology
        // have their bogeys, couplers, and front/rear extents rotated 180° around Y on the route.
        int carCount = topology.orderedCarriages().size();
        List<CarriageDefinition> orientedDefs = new ArrayList<>(carCount);
        for (int i = 0; i < carCount; i++) {
            CarriageDefinition rawDef = topology.definitions().get(topology.orderedCarriages().get(i));
            boolean rev = i < topology.reversed().size() && Boolean.TRUE.equals(topology.reversed().get(i));
            orientedDefs.add(rev ? reversedForRuntime(rawDef) : rawDef);
        }

        // Compute exact inter-carriage center spacings from actual coupled endpoints (routeOffset) when present,
        // falling back to extent sum so adjacent carriages never get pushed past coupler maxExtension.
        double[] spacings = new double[carCount];
        Map<UUID, CouplingEndpoint> epById = new HashMap<>();
        Map<UUID, Integer> epOwnerIdx = new HashMap<>();
        for (int i = 0; i < carCount; i++) {
            for (CouplingEndpoint ep : orientedDefs.get(i).couplings()) {
                epById.put(ep.id(), ep);
                epOwnerIdx.put(ep.id(), i);
            }
        }
        for (int i = 1; i < carCount; i++) {
            CarriageDefinition prevDef = orientedDefs.get(i - 1);
            CarriageDefinition def = orientedDefs.get(i);
            double spacing = prevDef.rearExtent() + def.frontExtent();
            for (CouplingConnection conn : topology.connections()) {
                Integer o1 = epOwnerIdx.get(conn.first());
                Integer o2 = epOwnerIdx.get(conn.second());
                if (o1 == null || o2 == null) continue;
                if (o1 == i - 1 && o2 == i) {
                    CouplingEndpoint ePrev = epById.get(conn.first());
                    CouplingEndpoint eCurr = epById.get(conn.second());
                    double exact = eCurr.routeOffset() - ePrev.routeOffset();
                    if (Double.isFinite(exact) && exact > 0.5) spacing = exact;
                    break;
                } else if (o1 == i && o2 == i - 1) {
                    CouplingEndpoint eCurr = epById.get(conn.first());
                    CouplingEndpoint ePrev = epById.get(conn.second());
                    double exact = eCurr.routeOffset() - ePrev.routeOffset();
                    if (Double.isFinite(exact) && exact > 0.5) spacing = exact;
                    break;
                }
            }
            spacings[i] = spacing;
        }

        // Compute exact forward/rear bogey envelope across ALL carriages so every bogey lands strictly inside [minD, maxD].
        double maxRelBogey = 0.0;
        double minRelBogey = 0.0;
        double relCenter = 0.0;
        for (int i = 0; i < carCount; i++) {
            if (i > 0) {
                relCenter -= spacings[i];
            }
            CarriageDefinition def = orientedDefs.get(i);
            for (BogeyDefinition b : def.bogeys()) {
                double off = b.offset() + b.mount().trackPivot().z();
                maxRelBogey = Math.max(maxRelBogey, relCenter + off);
                minRelBogey = Math.min(minRelBogey, relCenter + off);
            }
        }
        double leadFrontMargin = Math.max(0.0, maxRelBogey) + 0.1;
        double totalTrailSpan = Math.max(0.0, -minRelBogey) + 0.1;
        double cursor = anchorDist;
        if (Double.isFinite(minD) && Double.isFinite(maxD) && span >= leadFrontMargin + totalTrailSpan) {
            cursor = Math.max(minD + totalTrailSpan, Math.min(maxD - leadFrontMargin, anchorDist));
        } else if (Double.isFinite(minD) && Double.isFinite(maxD)) {
            cursor = Math.max(minD + 0.05, Math.min(maxD - 0.05, anchorDist));
        }

        double[] carDists = new double[carCount];
        for (int i = 0; i < carCount; i++) {
            double carDist = cursor;
            if (i > 0) {
                carDist = cursor - spacings[i];
                cursor = carDist;
            }
            carDists[i] = (Double.isFinite(minD) && Double.isFinite(maxD))
                    ? Math.max(minD, Math.min(maxD, carDist))
                    : carDist;
        }
        if (carCount > 1 && !topology.connections().isEmpty()
                && runtime.installConsistAtomic(orientedDefs, carDists, topology.speedMps(), topology.connections())) {
            return runtime;
        }
        for (int i = 0; i < carCount; i++) {
            runtime.addCarriage(orientedDefs.get(i), carDists[i], topology.speedMps());
        }
        for (CouplingConnection conn : topology.connections()) {
            try {
                runtime.couple(conn.first(), conn.second());
            } catch (RuntimeException ex) {
                LOG.log(Level.WARNING, "Failed to couple consist endpoints " + conn.first() + " <-> " + conn.second(), ex);
            }
        }
        return runtime;
    }

    private static Point3 halfTurn(Point3 point) {
        return new Point3(-point.x(), point.y(), -point.z());
    }

    private static CarriageDefinition reversedForRuntime(CarriageDefinition def) {
        List<BogeyDefinition> bogeys = def.baseBogeys().stream().map(b -> new BogeyDefinition(
                b.id(), b.modelId(), -b.offset(),
                b.geometry(), b.parameters(),
                new BogeyMount(halfTurn(b.mount().bodyPoint()), halfTurn(b.mount().trackPivot()),
                        b.mount().type(), b.mount().lateralLimit()),
                !b.reversed())).toList();
        List<CouplingEndpoint> endpoints = def.baseCouplings().stream().map(e -> new CouplingEndpoint(
                e.id(), halfTurn(e.blockCenter()), e.facing().opposite(), e.axis(),
                e.start(), e.complete(), e.kind(), e.maxExtension(), e.model(), e.adapter(), e.visual())).toList();
        return new CarriageDefinition(def.id(), bogeys, endpoints, def.frontExtent(), def.rearExtent(), def.floorHeight());
    }

    private static CarriageDefinition canonicalFromRuntime(CarriageDefinition runtimeDef, boolean carriageReversed) {
        return carriageReversed ? reversedForRuntime(runtimeDef) : runtimeDef;
    }

    /**
     * When a bound track edge beneath a bogey was replaced in {@link TrackNetwork} (e.g. chunk rebuild or
     * track split preserving physical continuity), actually rebinds {@code state.routeBinding} and
     * {@code state.runtime} onto the tangent-aligned replacement edge instead of running on a ghost edge.
     */
    private void rebindRouteOnReplacedEdge(ConsistTopology topology, ConsistState state, List<RegionPatch> patches) {
        RouteBinding binding = state.routeBinding;
        if (binding == null || binding.network() == null || topology.orderedCarriages().isEmpty()) return;
        TrackNetwork net = binding.network();
        Set<Long> removedIds = new HashSet<>();
        for (RegionPatch patch : patches) removedIds.addAll(patch.removed());

        boolean anyBogeyMissing = false;
        int minBogeySeg = Integer.MAX_VALUE;
        int maxBogeySeg = Integer.MIN_VALUE;
        TrackRoute currentRoute = binding.route();
        for (BogeyPosition bp : state.runtime.placement().bogeyPositions().values()) {
            double clamped = Math.max(currentRoute.minimumDistance(), Math.min(currentRoute.maximumDistance(), bp.distance()));
            int segIdx = currentRoute.segmentIndex(clamped);
            if (segIdx < minBogeySeg) minBogeySeg = segIdx;
            if (segIdx > maxBogeySeg) maxBogeySeg = segIdx;
            long eid = binding.edges().get(segIdx).edgeId();
            if (removedIds.contains(eid) || !net.hasEdge(eid)) {
                anyBogeyMissing = true;
            }
        }
        if (!anyBogeyMissing) {
            // Even if bogeys are still on valid edges, check whether an unoccupied head/tail edge
            // in binding.edges() was deleted/split (e.g. extending track ahead of the train). Trim off
            // the stale head/tail outside the bogey span so extendRouteIfNeeded can immediately re-walk!
            List<DirectedEdge> oldEdges = binding.edges();
            int n = oldEdges.size();
            if (minBogeySeg > maxBogeySeg || minBogeySeg < 0 || maxBogeySeg >= n) return;
            int validStart = minBogeySeg;
            while (validStart > 0) {
                long eid = oldEdges.get(validStart - 1).edgeId();
                if (removedIds.contains(eid) || !net.hasEdge(eid)) break;
                validStart--;
            }
            int validEnd = maxBogeySeg + 1;
            while (validEnd < n) {
                long eid = oldEdges.get(validEnd).edgeId();
                if (removedIds.contains(eid) || !net.hasEdge(eid)) break;
                validEnd++;
            }
            if (validStart > 0 || validEnd < n) {
                try {
                    double trimmedFront = validStart > 0 ? currentRoute.segmentStart(validStart) : 0.0;
                    TrackRoute sliced = currentRoute.slice(validStart, validEnd);
                    List<DirectedEdge> slicedEdges = List.copyOf(oldEdges.subList(validStart, validEnd));
                    state.runtime = state.runtime.rebind(sliced, -trimmedFront);
                    state.setRouteBinding(new RouteBinding(binding.dimensionId(), sliced, slicedEdges, net));
                    state.currentPlacement = state.runtime.placement();
                    extendRouteIfNeeded(state);
                } catch (RuntimeException ex) {
                    LOG.log(Level.FINE, "Failed trimming stale head/tail track edges", ex);
                }
            }
            return;
        }

        UUID leadCar = topology.orderedCarriages().get(0);
        CarriageDefinition orientedLead = state.runtime.placement().bodyPoses().containsKey(leadCar)
                ? state.runtime.definition(leadCar)
                : null;
        if (orientedLead == null || orientedLead.bogeys().isEmpty()) {
            CarriageDefinition rawLead = topology.definitions().get(leadCar);
            if (rawLead == null || rawLead.bogeys().isEmpty()) return;
            orientedLead = isEffectiveCarriageReversed(topology, leadCar) ? reversedForRuntime(rawLead) : rawLead;
        }
        BogeyDefinition refBogey = orientedLead.referenceBogey();
        BogeyPosition refPos = state.runtime.placement().bogeyPositions().get(refBogey.id());
        if (refPos == null) return;

        Point3 refWorld = new Point3(refPos.position().x(), refPos.position().y(), refPos.position().z());
        TrackGeometry.Vector oldTan = refPos.track().tangent();
        Point3 preferredForward = new Point3(oldTan.x(), oldTan.y(), oldTan.z());
        var nearestOpt = net.findNearestEdge(refWorld, 0.75, preferredForward);
        if (nearestOpt.isEmpty()) {
            nearestOpt = net.findNearestEdge(refWorld, 0.75);
        }
        if (nearestOpt.isEmpty()) return;
        var nearest = nearestOpt.get();
        long replId = nearest.edge().edgeId();
        if (removedIds.contains(replId) || !net.hasEdge(replId)) return;

        // Verify tangent alignment with the bogey's prior track tangent (pick matching or opposite direction)
        TrackGeometry.Sample replSample = net.arcLength(replId).sampleMetres(nearest.arcOffsetMeters(), false);
        double dot = oldTan.x() * replSample.tangent().x()
                + oldTan.y() * replSample.tangent().y()
                + oldTan.z() * replSample.tangent().z();
        if (Math.abs(dot) < 0.85) return;

        Direction replDir = dot >= 0.0 ? Direction.FORWARD : Direction.BACKWARD;
        double edgeLen = net.arcLength(replId).length();
        double arcFromStart = replDir == Direction.FORWARD
                ? nearest.arcOffsetMeters()
                : Math.max(0.0, edgeLen - nearest.arcOffsetMeters());
        DirectedEdge startEdge = new DirectedEdge(replId, replDir);
        double refBodyOffset = refBogey.offset() + refBogey.mount().trackPivot().z();

        try {
            double lookaheadM = requiredRouteLookahead(topology);
            TrackNetwork.ConnectedRoute connected = net.buildConnectedRoute(
                    startEdge, arcFromStart, lookaheadM, lookaheadM);
            double newCarCenterDist = connected.anchorRouteDistanceM() - refBodyOffset;
            double oldCarCenterDist = refPos.distance() - refBodyOffset;
            double deltaOffset = newCarCenterDist - oldCarCenterDist;
            state.runtime = state.runtime.rebind(connected.route(), deltaOffset);
            state.setRouteBinding(new RouteBinding(binding.dimensionId(), connected.route(), connected.edges(), net));
            state.currentPlacement = state.runtime.placement();
        } catch (RuntimeException ex) {
            LOG.log(Level.FINE, "Replacement track edge rebind failed; solver will evaluate derailment", ex);
        }
    }

    /**
     * Dynamically maintains an O(1)-bounded sliding-window {@code state.routeBinding} along
     * {@link TrackNetwork}: extends ahead/behind when bogeys approach within
     * {@link #ROUTE_EXTEND_MARGIN_M}, and trims passed edges beyond {@link #ROUTE_TRIM_THRESHOLD_M}
     * (keeping {@link #ROUTE_KEEP_MARGIN_M} on both sides of the consist's bogey span).
     */
    private void extendRouteIfNeeded(ConsistState state) {
        RouteBinding binding = state.routeBinding;
        if (binding == null || binding.network() == null || binding.edges().isEmpty()) return;
        TrackNetwork net = binding.network();
        TrackRoute route = binding.route();
        double minBogey = Double.POSITIVE_INFINITY;
        double maxBogey = Double.NEGATIVE_INFINITY;
        for (BogeyPosition bp : state.runtime.placement().bogeyPositions().values()) {
            if (bp.distance() < minBogey) minBogey = bp.distance();
            if (bp.distance() > maxBogey) maxBogey = bp.distance();
        }
        if (!Double.isFinite(minBogey) || !Double.isFinite(maxBogey)) return;

        double speedPad = Math.abs(state.lastSpeedMps) * 1.25;
        double extendMargin = Math.max(ROUTE_EXTEND_MARGIN_M, speedPad);
        double keepMargin = Math.max(ROUTE_KEEP_MARGIN_M, extendMargin + 32.0);
        double trimThreshold = Math.max(ROUTE_TRIM_THRESHOLD_M, keepMargin + ROUTE_EXTEND_CHUNK_M);

        double frontSlack = minBogey - route.minimumDistance();
        double backSlack = route.maximumDistance() - maxBogey;
        boolean needPrepend = frontSlack < extendMargin;
        boolean needAppend = backSlack < extendMargin;
        boolean needTrimFront = frontSlack > trimThreshold;
        boolean needTrimBack = backSlack > trimThreshold;
        if (!needPrepend && !needAppend && !needTrimFront && !needTrimBack) return;

        List<DirectedEdge> workingEdges = binding.edges();
        TrackRoute workingRoute = route;
        double trimmedFrontLen = 0.0;
        double prependedLen = 0.0;

        // 1. Trim passed edges FIRST (also when approaching the opposite end on closed loops shorter
        //    than trimThreshold so passed loop edges are released from usedIds before extending!).
        boolean trimFrontNow = (needTrimFront || (needAppend && frontSlack > keepMargin)) && workingEdges.size() > 1;
        boolean trimBackNow = (needTrimBack || (needPrepend && backSlack > keepMargin)) && workingEdges.size() > 1;
        if (trimFrontNow || trimBackNow) {
            int firstKeep = 0;
            int endKeep = workingEdges.size();
            if (trimFrontNow) {
                double trimFrontCutoff = minBogey - keepMargin;
                while (firstKeep + 1 < endKeep) {
                    double segEnd = workingRoute.segmentStart(firstKeep) + workingRoute.segmentLength(firstKeep);
                    if (segEnd <= trimFrontCutoff) {
                        firstKeep++;
                    } else {
                        break;
                    }
                }
                if (firstKeep > 0) {
                    trimmedFrontLen = workingRoute.segmentStart(firstKeep);
                }
            }
            if (trimBackNow) {
                double trimBackCutoff = maxBogey + keepMargin;
                while (endKeep - 1 > firstKeep) {
                    double segStart = workingRoute.segmentStart(endKeep - 1);
                    if (segStart >= trimBackCutoff) {
                        endKeep--;
                    } else {
                        break;
                    }
                }
            }
            if (firstKeep > 0 || endKeep < workingEdges.size()) {
                workingRoute = workingRoute.slice(firstKeep, endKeep);
                workingEdges = List.copyOf(workingEdges.subList(firstKeep, endKeep));
            }
        }

        // 2. Extend prepend (behind) and append (ahead) INDEPENDENTLY without blocking edges still
        //    occupied by this consist so long trains on closed loops wrap smoothly around the loop!
        if (needPrepend || needAppend) {
            if (needPrepend) {
                DirectedEdge headEdge = workingEdges.get(0);
                List<DirectedEdge> backWalk = walkWithPlan(
                        net, headEdge.reverse(), ROUTE_EXTEND_CHUNK_M, Set.of(), -state.manualSteer, state.plannedRoute);
                if (!backWalk.isEmpty()) {
                    List<DirectedEdge> acceptedBack = new ArrayList<>(backWalk.size());
                    List<TrackRoute.DirectedSegment> acceptedBeforeSegs = new ArrayList<>(backWalk.size());
                    double acceptedLen = 0.0;
                    // backWalk[0] is adjacent to headEdge; try full list first, else peel back to maximal connected prefix.
                    for (int i = backWalk.size() - 1; i >= 0; i--) {
                        DirectedEdge de = backWalk.get(i).reverse();
                        acceptedBack.add(de);
                        acceptedBeforeSegs.add(new TrackRoute.DirectedSegment(
                                net.arcLength(de.edgeId()), de.direction() == Direction.BACKWARD));
                    }
                    TrackRoute nextRoute = null;
                    int dropFront = 0;
                    while (dropFront < acceptedBack.size()) {
                        try {
                            List<TrackRoute.DirectedSegment> sub = dropFront == 0
                                    ? acceptedBeforeSegs
                                    : acceptedBeforeSegs.subList(dropFront, acceptedBeforeSegs.size());
                            nextRoute = workingRoute.extendedDirected(sub, List.of());
                            break;
                        } catch (RuntimeException ex) {
                            dropFront++;
                        }
                    }
                    if (nextRoute != null) {
                        List<DirectedEdge> keptPrepend = dropFront == 0
                                ? acceptedBack
                                : acceptedBack.subList(dropFront, acceptedBack.size());
                        for (DirectedEdge de : keptPrepend) {
                            acceptedLen += net.arcLength(de.edgeId()).length();
                        }
                        List<DirectedEdge> merged = new ArrayList<>(keptPrepend.size() + workingEdges.size());
                        merged.addAll(keptPrepend);
                        merged.addAll(workingEdges);
                        workingRoute = nextRoute;
                        workingEdges = merged;
                        prependedLen = acceptedLen;
                    }
                }
            }

            if (needAppend) {
                DirectedEdge tailEdge = workingEdges.get(workingEdges.size() - 1);
                List<DirectedEdge> appendEdges = walkWithPlan(
                        net, tailEdge, ROUTE_EXTEND_CHUNK_M, Set.of(), state.manualSteer, state.plannedRoute);
                if (!appendEdges.isEmpty()) {
                    List<TrackRoute.DirectedSegment> afterSegs = new ArrayList<>(appendEdges.size());
                    for (DirectedEdge de : appendEdges) {
                        afterSegs.add(new TrackRoute.DirectedSegment(
                                net.arcLength(de.edgeId()), de.direction() == Direction.BACKWARD));
                    }
                    TrackRoute nextRoute = null;
                    int keepCount = appendEdges.size();
                    while (keepCount > 0) {
                        try {
                            List<TrackRoute.DirectedSegment> sub = keepCount == afterSegs.size()
                                    ? afterSegs
                                    : afterSegs.subList(0, keepCount);
                            nextRoute = workingRoute.extendedDirected(List.of(), sub);
                            break;
                        } catch (RuntimeException ex) {
                            keepCount--;
                        }
                    }
                    if (nextRoute != null) {
                        List<DirectedEdge> keptAppend = keepCount == appendEdges.size()
                                ? appendEdges
                                : appendEdges.subList(0, keepCount);
                        List<DirectedEdge> merged = new ArrayList<>(workingEdges.size() + keptAppend.size());
                        merged.addAll(workingEdges);
                        merged.addAll(keptAppend);
                        workingRoute = nextRoute;
                        workingEdges = merged;
                    }
                }
            }
        }

        double deltaOffset = prependedLen - trimmedFrontLen;
        if (workingRoute == route && deltaOffset == 0.0) return;

        try {
            state.runtime = state.runtime.rebind(workingRoute, deltaOffset);
            state.setRouteBinding(new RouteBinding(binding.dimensionId(), workingRoute, workingEdges, net));
            state.currentPlacement = state.runtime.placement();
        } catch (RuntimeException ex) {
            LOG.log(Level.FINE, "Dynamic sliding-window route rebind skipped", ex);
        }
    }

    /**
     * Dynamically re-selects un-occupied upcoming turnout branches whenever the driver changes
     * manual steering ({@code A}/{@code D}) or advances onto a new edge while holding a steer key,
     * preserving every edge currently occupied by any bogey in the consist without position jump.
     */
    private void resteerUpcomingRouteIfNeeded(ConsistState state) {
        RouteBinding binding = state.routeBinding;
        if (binding == null || binding.network() == null || binding.edges().isEmpty()) return;
        int steer = state.manualSteer;
        boolean planChanged = state.plannedRouteRevision != state.appliedPlannedRouteRevision;
        if (steer == state.appliedManualSteer && steer == 0 && !planChanged) return;

        TrackNetwork net = binding.network();
        TrackRoute route = binding.route();
        List<DirectedEdge> currentEdges = binding.edges();
        int edgeCount = currentEdges.size();

        double minBogey = Double.POSITIVE_INFINITY;
        double maxBogey = Double.NEGATIVE_INFINITY;
        for (BogeyPosition bp : state.runtime.placement().bogeyPositions().values()) {
            if (bp.distance() < minBogey) minBogey = bp.distance();
            if (bp.distance() > maxBogey) maxBogey = bp.distance();
        }
        if (!Double.isFinite(minBogey) || !Double.isFinite(maxBogey)) return;

        int firstOcc = 0;
        for (int i = 0; i < edgeCount; i++) {
            double segEnd = route.segmentStart(i) + route.segmentLength(i);
            if (segEnd > minBogey - 0.5) {
                firstOcc = i;
                break;
            }
        }
        int lastOcc = edgeCount - 1;
        for (int i = edgeCount - 1; i >= firstOcc; i--) {
            double segStart = route.segmentStart(i);
            if (segStart < maxBogey + 0.5) {
                lastOcc = i;
                break;
            }
        }

        if (steer == state.appliedManualSteer
                && !planChanged
                && firstOcc == state.appliedSteerFirstIdx
                && lastOcc == state.appliedSteerLastIdx) {
            return;
        }

        List<DirectedEdge> occupied = currentEdges.subList(firstOcc, lastOcc + 1);

        List<DirectedEdge> newPrefix = List.of();
        double newPrefixLen = 0.0;
        List<DirectedEdge> backWalk = walkWithPlan(
                net, occupied.get(0).reverse(), INITIAL_ROUTE_LOOKAHEAD_M, Set.of(), -steer, state.plannedRoute);
        if (!backWalk.isEmpty()) {
            List<DirectedEdge> reversed = new ArrayList<>(backWalk.size());
            for (int i = backWalk.size() - 1; i >= 0; i--) {
                DirectedEdge de = backWalk.get(i).reverse();
                reversed.add(de);
                newPrefixLen += net.arcLength(de.edgeId()).length();
            }
            newPrefix = reversed;
        }

        List<DirectedEdge> newSuffix = walkWithPlan(
                net, occupied.get(occupied.size() - 1), INITIAL_ROUTE_LOOKAHEAD_M, Set.of(), steer, state.plannedRoute);

        List<DirectedEdge> newEdges = new ArrayList<>(newPrefix.size() + occupied.size() + newSuffix.size());
        newEdges.addAll(newPrefix);
        newEdges.addAll(occupied);
        newEdges.addAll(newSuffix);

        state.appliedManualSteer = steer;
        state.appliedPlannedRouteRevision = state.plannedRouteRevision;
        state.appliedSteerFirstIdx = firstOcc;
        state.appliedSteerLastIdx = lastOcc;

        if (newEdges.equals(currentEdges)) {
            return;
        }

        try {
            List<TrackRoute.DirectedSegment> segs = new ArrayList<>(newEdges.size());
            for (DirectedEdge de : newEdges) {
                segs.add(new TrackRoute.DirectedSegment(
                        net.arcLength(de.edgeId()), de.direction() == Direction.BACKWARD));
            }
            TrackRoute newRoute = TrackRoute.directed(segs);
            double oldPrefixLen = route.segmentStart(firstOcc);
            double deltaOffset = newPrefixLen - oldPrefixLen;
            state.runtime = state.runtime.rebind(newRoute, deltaOffset);
            state.setRouteBinding(new RouteBinding(binding.dimensionId(), newRoute, List.copyOf(newEdges), net));
            state.currentPlacement = state.runtime.placement();
            state.appliedSteerFirstIdx = newPrefix.size();
            state.appliedSteerLastIdx = newPrefix.size() + occupied.size() - 1;
        } catch (RuntimeException ex) {
            LOG.log(Level.FINE, "Manual turnout resteer rebind skipped", ex);
        }
    }

    /**
     * Walks forward from {@code startEdge} up to {@code targetLenM}, honoring an advisory
     * {@code plannedRoute} whenever {@code steer == 0} and {@code startEdge} appears on the plan,
     * then falling back to {@link TrackNetwork#walkForward} for any remaining distance.
     */
    private static List<DirectedEdge> walkWithPlan(
            TrackNetwork net,
            DirectedEdge startEdge,
            double targetLenM,
            Set<Long> usedIds,
            int steer,
            List<DirectedEdge> plan) {
        if (steer != 0 || plan == null || plan.isEmpty()) {
            return net.walkForward(startEdge, targetLenM, usedIds, steer);
        }
        int matchIdx = -1;
        for (int i = 0; i < plan.size(); i++) {
            if (plan.get(i).equals(startEdge)) {
                matchIdx = i;
                break;
            }
        }
        if (matchIdx < 0 || matchIdx + 1 >= plan.size()) {
            return net.walkForward(startEdge, targetLenM, usedIds, steer);
        }

        List<DirectedEdge> out = new ArrayList<>();
        boolean hasBlocked = usedIds != null && !usedIds.isEmpty();
        double walked = 0.0;
        DirectedEdge cursor = startEdge;
        for (int i = matchIdx + 1; i < plan.size() && walked < targetLenM; i++) {
            DirectedEdge next = plan.get(i);
            if (!net.hasEdge(next.edgeId()) || (hasBlocked && usedIds.contains(next.edgeId()))) {
                break;
            }
            // Verify exact topological continuity at the exit node of cursor.
            EdgeGeometry curGeo = net.graph().geometry(cursor.edgeId());
            EdgeGeometry nextGeo = net.graph().geometry(next.edgeId());
            long exitNode = cursor.direction() == Direction.FORWARD ? curGeo.toNode() : curGeo.fromNode();
            long enterNode = next.direction() == Direction.FORWARD ? nextGeo.fromNode() : nextGeo.toNode();
            if (exitNode != enterNode) {
                break;
            }
            double edgeLen = net.arcLength(next.edgeId()).length();
            if (!Double.isFinite(edgeLen) || edgeLen <= 1e-9) {
                break;
            }
            out.add(next);
            walked += edgeLen;
            cursor = next;
        }
        if (walked < targetLenM) {
            List<DirectedEdge> tail = net.walkForward(cursor, targetLenM - walked, usedIds, 0);
            if (!tail.isEmpty()) {
                out.addAll(tail);
            }
        }
        return out;
    }

    private Point3 savedLeadWorldPosition(ConsistTopology topology) {
        if (topology.orderedCarriages().isEmpty()) return null;
        UUID lead = topology.orderedCarriages().get(0);
        if (topology.derailState().isDerailed()) {
            DerailState.DerailedPose dp = topology.derailState().derailedCarriages().get(lead);
            if (dp != null) return dp.position();
        }
        Optional<CarriageBlockSpace> sp = consists.blockSpace(lead);
        if (sp.isPresent()) {
            Vec p = sp.get().worldPose().position();
            if (Math.abs(p.x()) + Math.abs(p.y()) + Math.abs(p.z()) > 1e-6) {
                return new Point3(p.x(), p.y(), p.z());
            }
        }
        return null;
    }

    private TrackPath anchoredStraightPathFor(ConsistTopology topology) {
        Point3 origin = savedLeadWorldPosition(topology);
        if (origin == null) return TrackPath.straight();
        TrackGeometry.Vector base = new TrackGeometry.Vector(origin.x(), origin.y(), origin.z());
        TrackGeometry.Vector tangent = new TrackGeometry.Vector(0.0, 0.0, -1.0);
        TrackGeometry.Vector normal = new TrackGeometry.Vector(0.0, 1.0, 0.0);
        return distance -> new TrackGeometry.Sample(
                new TrackGeometry.Vector(
                        base.x() + tangent.x() * distance,
                        base.y() + tangent.y() * distance,
                        base.z() + tangent.z() * distance),
                tangent, normal, 0.0);
    }

    /** Advances all active consists by {@code dtSeconds} (typically 0.05s = 1 server tick). */
    public Map<UUID, DynamicsOutput> tick(double dtSeconds) {
        tickIndex++;
        List<RegionPatch> patches = pendingTrackPatches.isEmpty()
                ? List.of() : List.copyOf(pendingTrackPatches);
        pendingTrackPatches.clear();

        // Clean up any externally cancelled/stale or already-connected coupling approaches before stepping.
        reconcileActiveApproachesBeforeTick();

        // Broad-phase approaching-coupler detection + automatic shared-domain preparation (zero attraction).
        double contactDt = (Double.isFinite(dtSeconds) && dtSeconds > 0.0)
                ? dtSeconds : VehicleContactPreparation.TICK_SECONDS;
        boolean needInterTrainChecks = !activeApproaches.isEmpty();
        if (!needInterTrainChecks && runtimes.size() >= 2) {
            boolean anyMovingOrPowered = false;
            for (ConsistTopology topo : consists.allConsists()) {
                ConsistState st = runtimes.get(topo.trainId());
                if (st == null) continue;
                if (Math.abs(st.lastSpeedMps) > 1e-5) {
                    anyMovingOrPowered = true;
                    break;
                }
                for (UUID cid : topo.orderedCarriages()) {
                    if (Math.abs(consists.commandForCarriage(cid).throttle()) > 1e-6) {
                        anyMovingOrPowered = true;
                        break;
                    }
                }
                if (anyMovingOrPowered) break;
            }
            if (anyMovingOrPowered) {
                needInterTrainChecks = anyTrainPairWithinBroadphase();
            }
        }
        if (needInterTrainChecks) {
            this.lastContactCandidates = VehicleContactPreparation.detect(this, contactDt);
            prepareAutomaticContactApproaches(this.lastContactCandidates);
        } else {
            this.lastContactCandidates = List.of();
        }

        // Snapshot collision hulls across all consists prior to stepping
        List<TrainCollisionHull> allHulls = needInterTrainChecks ? buildCollisionHulls() : List.of();
        Map<UUID, DynamicsOutput> outputs = new LinkedHashMap<>();

        // Step active multi-tick coupling approaches once per shared runtime and commit upon engagement.
        Set<UUID> handledTrains = activeApproaches.isEmpty() ? Set.of() : new HashSet<>();
        if (!activeApproaches.isEmpty()) {
            for (ActiveApproach aa : List.copyOf(activeApproaches)) {
                tickActiveApproach(aa, dtSeconds, patches, allHulls, handledTrains, outputs);
            }
        }

        for (ConsistTopology topology : consists.allConsists()) {
            if (handledTrains.contains(topology.trainId())) continue;
            ConsistState state = runtimes.get(topology.trainId());
            if (state == null) continue;

            // Stationary-consist sleep fast-path: once a non-derailed consist has stayed at zero speed
            // for >= 2 consecutive ticks under identical commands (so slope/brake equilibrium is verified),
            // unchanged track topology, unchanged steer/planned route, and no patches, skip full solver!
            boolean allThrottleZero = true;
            long cmdHash = 17L;
            for (UUID cid : topology.orderedCarriages()) {
                TrainCommand cmd = consists.commandForCarriage(cid);
                if (Math.abs(cmd.throttle()) > 1e-6) {
                    allThrottleZero = false;
                }
                cmdHash = cmdHash * 31L + Double.doubleToLongBits(cmd.throttle());
                cmdHash = cmdHash * 31L + Double.doubleToLongBits(cmd.brake());
            }
            RouteBinding rb = state.routeBinding;
            long curTrackRev = (rb != null && rb.network() != null) ? rb.network().topologyRevision() : Long.MIN_VALUE;
            boolean canSleep = !topology.derailState().isDerailed()
                    && patches.isEmpty()
                    && allThrottleZero
                    && state.consecutiveZeroSpeedTicks >= 2
                    && cmdHash == state.lastCheckedCommandHash
                    && Math.abs(state.lastSpeedMps) <= 1e-9
                    && state.lastAccelMps2 == 0.0
                    && state.currentPlacement != null
                    && rb != null
                    && curTrackRev != Long.MIN_VALUE
                    && curTrackRev == state.lastCheckedTrackTopoRev
                    && state.manualSteer == state.lastCheckedManualSteer
                    && state.plannedRouteRevision == state.lastCheckedPlannedRouteRev;
            if (canSleep) {
                state.previousPlacement = state.currentPlacement;
                continue;
            }

            if (!topology.derailState().isDerailed()) {
                rebindRouteOnReplacedEdge(topology, state, patches);
                resteerUpcomingRouteIfNeeded(state);
                extendRouteIfNeeded(state);
            }
            RouteBinding postRb = state.routeBinding;
            state.lastCheckedTrackTopoRev = (postRb != null && postRb.network() != null)
                    ? postRb.network().topologyRevision() : Long.MIN_VALUE;
            state.lastCheckedManualSteer = state.manualSteer;
            state.lastCheckedPlannedRouteRev = state.plannedRouteRevision;
            state.lastCheckedCommandHash = cmdHash;
            state.runtime.dynamicsMultipliers(accelerationMultiplier, brakingMultiplier);
            Set<UUID> powered;
            if (willow.train.hexie.running.dynamics.TractionPowerSources.hasSources()) {
                powered = new HashSet<>();
                for (UUID cid : topology.orderedCarriages()) {
                    CarriageBlockSpace space = consists.blockSpace(cid).orElse(null);
                    if (space != null && willow.train.hexie.running.dynamics.TractionPowerSources.isPowered(space)) {
                        powered.add(cid);
                    }
                }
            } else {
                powered = Set.of();
            }
            state.runtime.poweredCarriages(powered, linePowerMultiplier);
            state.previousPlacement = state.currentPlacement;

            Map<UUID, TrainCommand> commands = new LinkedHashMap<>();
            for (UUID cid : topology.orderedCarriages()) {
                commands.put(cid, consists.commandForCarriage(cid));
            }

            DynamicsSolver solver = (state.solverId == null || state.solverId.isBlank())
                    ? solvers.active()
                    : solvers.find(state.solverId).orElseGet(solvers::active);
            if (solver == null) solver = DefaultRailDynamicsSolver.INSTANCE;
            DynamicsInput input = new DynamicsInput(
                    topology.trainId(),
                    tickIndex,
                    dtSeconds,
                    state.runtime,
                    commands,
                    Set.of(),
                    Set.of(),
                    topology.derailState(),
                    state.routeBinding,
                    patches,
                    allHulls,
                    false);

            DynamicsOutput out = solver.solve(input);
            double prevSpeed = state.lastSpeedMps;
            state.currentPlacement = out.placement();
            state.lastSpeedMps = out.consistSpeedMps();
            double rawAccel = (Double.isFinite(dtSeconds) && dtSeconds > 1e-6)
                    ? (out.consistSpeedMps() - prevSpeed) / dtSeconds
                    : 0.0;
            state.lastAccelMps2 = (out.derailState().isDerailed() || !Double.isFinite(rawAccel))
                    ? 0.0
                    : normalizeZero(rawAccel);
            state.hitTrackEnd = out.hitTrackEnd();
            if (Math.abs(state.lastSpeedMps) <= 1e-9 && state.lastAccelMps2 == 0.0 && !out.derailState().isDerailed()) {
                state.consecutiveZeroSpeedTicks = Math.min(state.consecutiveZeroSpeedTicks + 1, 100);
            } else {
                state.consecutiveZeroSpeedTicks = 0;
            }

            ConsistTopology updatedTopology = consists.updateMotionState(
                    topology.trainId(),
                    out.consistSpeedMps(),
                    state.runtime.brakingMultiplier(),
                    out.derailState());

            syncCarriageSpacesAndFrames(updatedTopology, state);

            for (ConsistMotionStep step : out.feedbackSteps()) {
                feedbackSinks.onMotionStep(step);
            }
            outputs.put(topology.trainId(), out);
        }
        return outputs;
    }

    private void tickActiveApproach(
            ActiveApproach aa,
            double dtSeconds,
            List<RegionPatch> patches,
            List<TrainCollisionHull> allHulls,
            Set<UUID> handledTrains,
            Map<UUID, DynamicsOutput> outputs) {
        ConsistState stateA = runtimes.get(aa.trainA);
        ConsistState stateB = runtimes.get(aa.trainB);
        ConsistTopology topoA = consists.consist(aa.trainA).orElse(null);
        ConsistTopology topoB = consists.consist(aa.trainB).orElse(null);
        if (stateA == null || stateB == null || topoA == null || topoB == null
                || stateA.runtime != stateB.runtime) {
            activeApproaches.remove(aa);
            return;
        }
        if (topoA.derailState().isDerailed() || topoB.derailState().isDerailed()) {
            separateApproachRuntimes(aa);
            return;
        }

        handledTrains.add(aa.trainA);
        handledTrains.add(aa.trainB);

        rebindRouteOnReplacedEdge(topoA, stateA, patches);
        extendRouteIfNeeded(stateA);
        stateB.runtime = stateA.runtime;
        stateB.setRouteBinding(stateA.routeBinding);
        stateB.currentPlacement = stateA.currentPlacement;

        VehicleRuntime combined = stateA.runtime;
        combined.dynamicsMultipliers(accelerationMultiplier, brakingMultiplier);
        Set<UUID> powered = new HashSet<>();
        for (UUID cid : topoA.orderedCarriages()) {
            CarriageBlockSpace space = consists.blockSpace(cid).orElse(null);
            if (space != null && willow.train.hexie.running.dynamics.TractionPowerSources.isPowered(space)) {
                powered.add(cid);
            }
        }
        for (UUID cid : topoB.orderedCarriages()) {
            CarriageBlockSpace space = consists.blockSpace(cid).orElse(null);
            if (space != null && willow.train.hexie.running.dynamics.TractionPowerSources.isPowered(space)) {
                powered.add(cid);
            }
        }
        combined.poweredCarriages(powered, linePowerMultiplier);
        stateA.previousPlacement = stateA.currentPlacement;
        stateB.previousPlacement = stateB.currentPlacement;

        Map<UUID, TrainCommand> commands = new LinkedHashMap<>();
        for (UUID cid : topoA.orderedCarriages()) {
            commands.put(cid, consists.commandForCarriage(cid));
        }
        for (UUID cid : topoB.orderedCarriages()) {
            TrainCommand cmd = consists.commandForCarriage(cid);
            commands.put(cid, aa.reverseSecond
                    ? new TrainCommand(normalizeZero(-cmd.throttle()), cmd.brake())
                    : cmd);
        }

        List<TrainCollisionHull> approachOtherHulls = new ArrayList<>(allHulls.size());
        for (TrainCollisionHull hull : allHulls) {
            if (!hull.trainId().equals(aa.trainA) && !hull.trainId().equals(aa.trainB)) {
                approachOtherHulls.add(hull);
            }
        }

        DynamicsSolver solver = (stateA.solverId == null || stateA.solverId.isBlank())
                ? solvers.active()
                : solvers.find(stateA.solverId).orElseGet(solvers::active);
        if (solver == null) solver = DefaultRailDynamicsSolver.INSTANCE;

        DerailState combinedDerailInput = topoA.derailState().isAtTrackEnd()
                ? topoA.derailState()
                : (topoB.derailState().isAtTrackEnd() ? topoB.derailState() : DerailState.ON_TRACK);
        DynamicsInput input = new DynamicsInput(
                topoA.trainId(),
                tickIndex,
                dtSeconds,
                combined,
                commands,
                Set.of(),
                Set.of(),
                combinedDerailInput,
                stateA.routeBinding,
                patches,
                approachOtherHulls,
                false);

        DynamicsOutput out = solver.solve(input);

        ActiveApproach completed = resolveConnectedApproach(combined, aa, topoA, topoB);
        if (completed != null) {
            ConsistTopology merged = commitApproachCompletion(completed, combined, stateA.routeBinding);
            stateA.currentPlacement = out.placement();
            double mergedSpeed = out.derailState().isDerailed()
                    ? out.carriageSpeeds().getOrDefault(merged.frontCarriageId(), out.consistSpeedMps())
                    : combined.speed(merged.frontCarriageId());
            double prevSpeedA = stateA.lastSpeedMps;
            stateA.lastSpeedMps = mergedSpeed;
            double mergedAccel = (Double.isFinite(dtSeconds) && dtSeconds > 1e-6)
                    ? (mergedSpeed - prevSpeedA) / dtSeconds
                    : 0.0;
            stateA.lastAccelMps2 = (out.derailState().isDerailed() || !Double.isFinite(mergedAccel))
                    ? 0.0
                    : normalizeZero(mergedAccel);
            stateA.hitTrackEnd = out.hitTrackEnd();

            ConsistTopology updated = consists.updateMotionState(
                    merged.trainId(),
                    mergedSpeed,
                    combined.brakingMultiplier(),
                    out.derailState());
            syncCarriageSpacesAndFrames(updated, stateA);

            for (ConsistMotionStep step : out.feedbackSteps()) {
                feedbackSinks.onMotionStep(step);
            }
            outputs.put(merged.trainId(), out);
            return;
        }

        boolean derailed = out.derailState().isDerailed();
        boolean stillPending = !derailed && isApproachStillActive(combined, aa, dtSeconds);
        DerailState derailA = derailed
                ? out.derailState().subsetForCarriages(topoA.orderedCarriages())
                : out.derailState();
        DerailState derailB = derailed
                ? (aa.reverseSecond
                        ? unreverseDerailState(out.derailState(), topoB.orderedCarriages())
                        : out.derailState().subsetForCarriages(topoB.orderedCarriages()))
                : out.derailState();

        stateA.currentPlacement = out.placement();
        stateB.currentPlacement = out.placement();
        if (!stillPending) {
            separateApproachRuntimes(aa);
            stateA = runtimes.get(aa.trainA);
            stateB = runtimes.get(aa.trainB);
        }

        DynamicsOutput outA = sliceOutputForConsist(out, topoA, derailA, false);
        DynamicsOutput outB = sliceOutputForConsist(out, topoB, derailB, aa.reverseSecond);

        if (stateA != null) {
            double prevSpeedA = stateA.lastSpeedMps;
            stateA.lastSpeedMps = outA.consistSpeedMps();
            double accelA = (Double.isFinite(dtSeconds) && dtSeconds > 1e-6)
                    ? (outA.consistSpeedMps() - prevSpeedA) / dtSeconds
                    : 0.0;
            stateA.lastAccelMps2 = (derailA.isDerailed() || !Double.isFinite(accelA))
                    ? 0.0
                    : normalizeZero(accelA);
            stateA.hitTrackEnd = outA.hitTrackEnd();
            ConsistTopology updatedA = consists.updateMotionState(
                    topoA.trainId(),
                    outA.consistSpeedMps(),
                    combined.brakingMultiplier(),
                    derailA);
            syncCarriageSpacesAndFrames(updatedA, stateA);
        }
        if (stateB != null) {
            double prevSpeedB = stateB.lastSpeedMps;
            stateB.lastSpeedMps = outB.consistSpeedMps();
            double accelB = (Double.isFinite(dtSeconds) && dtSeconds > 1e-6)
                    ? (outB.consistSpeedMps() - prevSpeedB) / dtSeconds
                    : 0.0;
            stateB.lastAccelMps2 = (derailB.isDerailed() || !Double.isFinite(accelB))
                    ? 0.0
                    : normalizeZero(accelB);
            stateB.hitTrackEnd = outB.hitTrackEnd();
            ConsistTopology updatedB = consists.updateMotionState(
                    topoB.trainId(),
                    outB.consistSpeedMps(),
                    combined.brakingMultiplier(),
                    derailB);
            syncCarriageSpacesAndFrames(updatedB, stateB);
        }

        for (ConsistMotionStep step : outA.feedbackSteps()) {
            feedbackSinks.onMotionStep(step);
        }
        for (ConsistMotionStep step : outB.feedbackSteps()) {
            feedbackSinks.onMotionStep(step);
        }
        outputs.put(topoA.trainId(), outA);
        outputs.put(topoB.trainId(), outB);
    }

    private static double normalizeZero(double value) {
        return value == 0.0 ? 0.0 : value;
    }

    private static DerailState unreverseDerailState(DerailState derailState, List<UUID> carriageIds) {
        DerailState subset = derailState.subsetForCarriages(carriageIds);
        if (!subset.isDerailed() || subset.derailedCarriages().isEmpty()) {
            return subset;
        }
        Map<UUID, DerailState.DerailedPose> unreversed = new LinkedHashMap<>(subset.derailedCarriages().size() * 2);
        for (Map.Entry<UUID, DerailState.DerailedPose> e : subset.derailedCarriages().entrySet()) {
            DerailState.DerailedPose p = e.getValue();
            unreversed.put(e.getKey(), new DerailState.DerailedPose(
                    p.position(),
                    p.yaw() + Math.PI,
                    -p.pitch(),
                    -p.roll(),
                    normalizeZero(-p.residualSpeedMps())));
        }
        return DerailState.derailed(subset.reason(), subset.detail(), unreversed);
    }

    private static DynamicsOutput sliceOutputForConsist(
            DynamicsOutput out, ConsistTopology topo, DerailState derailState, boolean reverseSign) {
        double sign = reverseSign ? -1.0 : 1.0;
        Set<UUID> cars = Set.copyOf(topo.orderedCarriages());
        Map<UUID, Double> carSpeeds = new LinkedHashMap<>(topo.orderedCarriages().size() * 2);
        Map<UUID, Double> carDeltaS = new LinkedHashMap<>(topo.orderedCarriages().size() * 2);
        Set<UUID> bogeyIds = new HashSet<>();
        for (UUID cid : topo.orderedCarriages()) {
            Double sp = out.carriageSpeeds().get(cid);
            if (sp != null) carSpeeds.put(cid, normalizeZero(sp * sign));
            Double ds = out.carriageDeltaS().get(cid);
            if (ds != null) carDeltaS.put(cid, normalizeZero(ds * sign));
            CarriageDefinition def = topo.definitions().get(cid);
            if (def != null) {
                for (BogeyDefinition b : def.bogeys()) {
                    bogeyIds.add(b.id());
                }
            }
        }
        Map<UUID, Double> bogeySpeeds = new LinkedHashMap<>(bogeyIds.size() * 2);
        for (UUID bid : bogeyIds) {
            Double bs = out.bogeySpeeds().get(bid);
            if (bs != null) bogeySpeeds.put(bid, normalizeZero(bs * sign));
        }
        UUID leadCar = topo.frontCarriageId();
        double consistSpeed = carSpeeds.getOrDefault(leadCar, 0.0);
        double consistDelta = carDeltaS.getOrDefault(leadCar, 0.0);
        boolean stopped = Math.abs(consistSpeed) <= DefaultRailDynamicsSolver.STANDSTILL_EPSILON_MPS;
        int dir = consistSpeed > DefaultRailDynamicsSolver.STANDSTILL_EPSILON_MPS ? 1
                : (consistSpeed < -DefaultRailDynamicsSolver.STANDSTILL_EPSILON_MPS ? -1 : 0);
        boolean doorsReady = stopped && !derailState.isDerailed();

        List<ConsistMotionStep> steps = new ArrayList<>(out.feedbackSteps().size());
        for (ConsistMotionStep step : out.feedbackSteps()) {
            List<ConsistMotionStep.BogeyTrackSample> samples = new ArrayList<>();
            for (ConsistMotionStep.BogeyTrackSample s : step.bogeySamples()) {
                if (!cars.contains(s.carriageId())) continue;
                if (reverseSign) {
                    Point3 t = s.tangent();
                    samples.add(new ConsistMotionStep.BogeyTrackSample(
                            s.bogeyId(),
                            s.carriageId(),
                            s.edgeId(),
                            s.edgeArcLengthM(),
                            s.edgeDirection().opposite(),
                            s.routeDistanceM(),
                            s.worldPosition(),
                            new Point3(normalizeZero(-t.x()), normalizeZero(-t.y()), normalizeZero(-t.z())),
                            s.normal(),
                            normalizeZero(-s.wheelRpm()),
                            s.driveRpm()));
                } else {
                    samples.add(s);
                }
            }
            steps.add(new ConsistMotionStep(
                    topo.trainId(),
                    step.tickIndex(),
                    step.dtSeconds(),
                    consistDelta,
                    consistSpeed,
                    dir,
                    stopped,
                    doorsReady,
                    derailState,
                    samples));
        }
        return new DynamicsOutput(
                out.placement(),
                derailState,
                carSpeeds,
                bogeySpeeds,
                carDeltaS,
                consistDelta,
                consistSpeed,
                out.hitTrackEnd(),
                out.collided(),
                out.collidedWithTrainId(),
                out.collisionPoint(),
                out.collisionCombinedSpeedMps(),
                steps);
    }

    /** Returns the previous-tick orthonormal {@link SupportFrame} for a carriage (used by Z0 {@code PlayerCarrySolver}). */
    public Optional<SupportFrame> previousSupportFrame(UUID carriageId) {
        return Optional.ofNullable(prevSupportFrames.get(carriageId));
    }

    /** Returns the current-tick orthonormal {@link SupportFrame} for a carriage. */
    public Optional<SupportFrame> currentSupportFrame(UUID carriageId) {
        return Optional.ofNullable(currSupportFrames.get(carriageId));
    }

    /** Builds a local-space {@link CollisionProvider} directly over a carriage's occupied {@link CarriageBlockSpace} cells. */
    public CollisionProvider localCollisionProvider(UUID carriageId) {
        CarriageBlockSpace space = consists.blockSpace(carriageId).orElse(null);
        if (space == null) return query -> List.of();
        return query -> {
            List<AABB> hits = new ArrayList<>();
            int minX = (int) Math.floor(query.min().x()) - 1;
            int minY = (int) Math.floor(query.min().y()) - 1;
            int minZ = (int) Math.floor(query.min().z()) - 1;
            int maxX = (int) Math.floor(query.max().x()) + 1;
            int maxY = (int) Math.floor(query.max().y()) + 1;
            int maxZ = (int) Math.floor(query.max().z()) + 1;
            for (Cell c : space.cells().keySet()) {
                if (c.x() < minX || c.x() > maxX || c.y() < minY || c.y() > maxY || c.z() < minZ || c.z() > maxZ) {
                    continue;
                }
                AABB box = new AABB(c.x(), c.y(), c.z(), c.x() + 1.0, c.y() + 1.0, c.z() + 1.0);
                if (box.min().x() < query.max().x() && box.max().x() > query.min().x()
                        && box.min().y() < query.max().y() && box.max().y() > query.min().y()
                        && box.min().z() < query.max().z() && box.max().z() > query.min().z()) {
                    hits.add(box);
                }
            }
            return hits;
        };
    }

    /** Encodes current world poses of all consists into a compact binary S2C payload for client rendering &amp; carry. */
    public byte[] encodePoseSyncPayload() {
        var baos = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(baos)) {
            List<ConsistTopology> all = new ArrayList<>(consists.allConsists());
            int totalCars = 0;
            for (ConsistTopology t : all) totalCars += t.orderedCarriages().size();
            out.writeInt(totalCars);
            for (ConsistTopology topo : all) {
                ConsistState st = runtimes.get(topo.trainId());
                Solution sol = st == null ? null : st.currentPlacement;
                for (UUID cid : topo.orderedCarriages()) {
                    CarriageDefinition def = topo.definitions().get(cid);
                    BodyPose bp = resolveEffectiveBodyPose(topo, sol, cid);
                    out.writeLong(topo.trainId().getMostSignificantBits());
                    out.writeLong(topo.trainId().getLeastSignificantBits());
                    out.writeLong(cid.getMostSignificantBits());
                    out.writeLong(cid.getLeastSignificantBits());
                    out.writeDouble(bp.position().x());
                    out.writeDouble(bp.position().y());
                    out.writeDouble(bp.position().z());
                    out.writeDouble(bp.yaw());
                    out.writeDouble(bp.pitch());
                    out.writeDouble(bp.roll());
                    out.writeDouble(topo.speedMps());
                    out.writeByte(topo.derailState().status().ordinal());

                    List<BogeyDefinition> bogeys = def == null ? List.of() : def.bogeys();
                    boolean carReversed = isEffectiveCarriageReversed(topo, cid);
                    boolean derailed = topo.derailState().isDerailed();
                    out.writeInt(bogeys.size());
                    for (int bi = 0; bi < bogeys.size(); bi++) {
                        BogeyDefinition bd = bogeys.get(bi);
                        BogeyPosition bpos = sol == null ? null : sol.bogeyPositions().get(bd.id());
                        out.writeLong(bd.id().getMostSignificantBits());
                        out.writeLong(bd.id().getLeastSignificantBits());
                        byte[] midBytes = bd.modelId().getBytes(java.nio.charset.StandardCharsets.UTF_8);
                        out.writeInt(midBytes.length);
                        out.write(midBytes);
                        // Canonical bogey bodyMount; bp = resolveEffectiveBodyPose already applies 180-deg Y rotation when reversed!
                        Point3 rawMount = bd.mount().bodyPoint();
                        double mx = rawMount.x();
                        double my = rawMount.y();
                        double mz = rawMount.z();
                        if (derailed) {
                            // Exact Create derailment animation (Ref SnapshotBogeyAnimation.java:167-176):
                            // horizontal heading bp.yaw() + deterministic per-bogey skew in [-30..+29] deg (never 0),
                            // and rail-surface position = worldMount - (0, trackPivot.y, 0) so bogeyMechanicalPose lands at worldMount.
                            double derailYaw = bp.yaw() + Math.toRadians(createDerailSkewDegrees(bd.id()));
                            TrackGeometry.Vector worldMount = bp.transform(rawMount);
                            double pivotY = bd.mount().trackPivot().y();
                            out.writeDouble(worldMount.x());
                            out.writeDouble(worldMount.y() - pivotY);
                            out.writeDouble(worldMount.z());
                            out.writeDouble(-Math.sin(derailYaw));
                            out.writeDouble(0.0);
                            out.writeDouble(-Math.cos(derailYaw));
                            out.writeDouble(0.0);
                            out.writeDouble(1.0);
                            out.writeDouble(0.0);
                            out.writeDouble(0.0);
                            out.writeBoolean(bd.reversed());
                            out.writeDouble(mx); out.writeDouble(my); out.writeDouble(mz);
                        } else if (bpos != null) {
                            // Carriage reversal rotates bogey heading 180 deg around Y (NEVER Z-mirrors handedness!)
                            double tanSign = carReversed ? -1.0 : 1.0;
                            out.writeDouble(bpos.position().x());
                            out.writeDouble(bpos.position().y());
                            out.writeDouble(bpos.position().z());
                            out.writeDouble(bpos.track().tangent().x() * tanSign);
                            out.writeDouble(bpos.track().tangent().y() * tanSign);
                            out.writeDouble(bpos.track().tangent().z() * tanSign);
                            out.writeDouble(bpos.track().normal().x());
                            out.writeDouble(bpos.track().normal().y());
                            out.writeDouble(bpos.track().normal().z());
                            double bSpeed = st != null ? st.runtime.bogeySpeed(bd.id()) : 0.0;
                            double rpm = (bSpeed * tanSign) * 60.0 / (2.0 * Math.PI * bd.parameters().wheelRadiusM());
                            out.writeDouble(rpm);
                            out.writeBoolean(bd.reversed());
                            out.writeDouble(mx); out.writeDouble(my); out.writeDouble(mz);
                        } else {
                            double tanSign = carReversed ? -1.0 : 1.0;
                            out.writeDouble(bp.position().x());
                            out.writeDouble(bp.position().y());
                            out.writeDouble(bp.position().z());
                            out.writeDouble(0.0); out.writeDouble(0.0); out.writeDouble(-1.0 * tanSign);
                            out.writeDouble(0.0); out.writeDouble(1.0); out.writeDouble(0.0);
                            out.writeDouble(0.0);
                            out.writeBoolean(bd.reversed());
                            out.writeDouble(mx); out.writeDouble(my); out.writeDouble(mz);
                        }
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return baos.toByteArray();
    }

    public static List<ClientCarriagePose> decodePoseSyncPayload(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return List.of();
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            int n = in.readInt();
            if (n < 0 || n > MAX_POSE_SYNC_CARRIAGES) throw new IOException("Invalid carriage pose count: " + n);
            DerailState.Status[] statuses = DerailState.Status.values();
            List<ClientCarriagePose> result = new ArrayList<>(Math.min(n, 64));
            for (int i = 0; i < n; i++) {
                UUID tid = new UUID(in.readLong(), in.readLong());
                UUID cid = new UUID(in.readLong(), in.readLong());
                BodyPose bp = new BodyPose(
                        new TrackGeometry.Vector(in.readDouble(), in.readDouble(), in.readDouble()),
                        in.readDouble(), in.readDouble(), in.readDouble());
                double speed = in.readDouble();
                if (!Double.isFinite(speed)) throw new IOException("Non-finite carriage speed");
                int statusOrd = in.readUnsignedByte();
                if (statusOrd < 0 || statusOrd >= statuses.length) {
                    throw new IOException("Invalid derail status ordinal: " + statusOrd);
                }
                DerailState.Status status = statuses[statusOrd];
                int bn = in.readInt();
                if (bn < 0 || bn > MAX_POSE_SYNC_BOGEYS_PER_CARRIAGE) {
                    throw new IOException("Invalid bogey count: " + bn);
                }
                Map<UUID, ClientCarriagePose.BogeySample> bogeys = new LinkedHashMap<>(Math.min(bn, 16));
                for (int j = 0; j < bn; j++) {
                    UUID bid = new UUID(in.readLong(), in.readLong());
                    int mlen = in.readInt();
                    if (mlen < 0 || mlen > MAX_POSE_SYNC_MODEL_ID_BYTES) {
                        throw new IOException("Invalid bogey modelId length: " + mlen);
                    }
                    byte[] midBytes = in.readNBytes(mlen);
                    if (midBytes.length != mlen) {
                        throw new EOFException("Truncated bogey modelId");
                    }
                    String mid = new String(midBytes, java.nio.charset.StandardCharsets.UTF_8);
                    Point3 pos = new Point3(in.readDouble(), in.readDouble(), in.readDouble());
                    Point3 tan = new Point3(in.readDouble(), in.readDouble(), in.readDouble());
                    Point3 up = new Point3(in.readDouble(), in.readDouble(), in.readDouble());
                    double rpm = in.readDouble();
                    if (!Double.isFinite(rpm)) throw new IOException("Non-finite bogey wheel RPM");
                    boolean rev = in.readBoolean();
                    Point3 bodyMount = new Point3(in.readDouble(), in.readDouble(), in.readDouble());
                    bogeys.put(bid, new ClientCarriagePose.BogeySample(bid, mid, pos, tan, up, rpm, rev, bodyMount));
                }
                result.add(new ClientCarriagePose(tid, cid, bp, bogeys, speed, status));
            }
            if (in.read() != -1) {
                throw new IOException("Trailing bytes in consist pose sync payload");
            }
            return result;
        } catch (IOException e) {
            throw new IllegalArgumentException("Invalid consist pose sync payload", e);
        }
    }

    /** Lightweight O(1) sync status probe avoiding full metadata/region extraction for unchanged stationary trains. */
    public record TrainMotionStatus(
            long metaRevision,
            DerailState.Status derailStatus,
            int routeRevision,
            boolean stopped,
            float speedMps,
            float accelMps2) {}

    public Optional<TrainMotionStatus> probeTrainMotionStatus(UUID trainId) {
        if (trainId == null) return Optional.empty();
        ConsistTopology topo = consists.consist(trainId).orElse(null);
        ConsistState state = runtimes.get(trainId);
        if (topo == null || state == null) return Optional.empty();
        double rawSpeed = state.lastSpeedMps;
        double rawAccel = state.lastAccelMps2;
        boolean stopped = Math.abs(rawSpeed) <= DefaultRailDynamicsSolver.STANDSTILL_EPSILON_MPS;
        return Optional.of(new TrainMotionStatus(
                state.metaRevision,
                topo.derailState().status(),
                state.routeRevision,
                stopped,
                stopped ? 0.0f : (float) rawSpeed,
                stopped ? 0.0f : (float) rawAccel));
    }

    /**
     * Read-only extraction of rare static train metadata ({@link TrainMotionProtocol.TrainMetaMsg})
     * for Channel 2 on-track scalar motion synchronization.
     */
    public Optional<TrainMotionProtocol.TrainMetaMsg> extractTrainMeta(UUID trainId) {
        if (trainId == null) return Optional.empty();
        ConsistTopology topo = consists.consist(trainId).orElse(null);
        ConsistState state = runtimes.get(trainId);
        if (topo == null || state == null) return Optional.empty();
        List<TrainMotionProtocol.CarriageMeta> carMetas = new ArrayList<>(topo.orderedCarriages().size());
        for (UUID cid : topo.orderedCarriages()) {
            CarriageDefinition def = topo.definitions().get(cid);
            if (def == null) continue;
            boolean carReversed = isEffectiveCarriageReversed(topo, cid);
            float floorOffsetM = (float) def.floorOffset();
            List<BogeyDefinition> bogeys = def.bogeys();
            List<TrainMotionProtocol.BogeyMeta> bogeyMetas = new ArrayList<>(bogeys.size());
            for (BogeyDefinition bd : bogeys) {
                Point3 mount = bd.mount().bodyPoint();
                Point3 trackPivot = bd.mount().trackPivot();
                bogeyMetas.add(new TrainMotionProtocol.BogeyMeta(
                        bd.id(),
                        bd.modelId(),
                        (float) bd.parameters().wheelRadiusM(),
                        bd.reversed(),
                        (float) mount.x(),
                        (float) mount.y(),
                        (float) mount.z(),
                        (float) trackPivot.x(),
                        (float) trackPivot.y(),
                        (float) trackPivot.z()));
            }
            carMetas.add(new TrainMotionProtocol.CarriageMeta(cid, carReversed, floorOffsetM, bogeyMetas));
        }
        return Optional.of(new TrainMotionProtocol.TrainMetaMsg(
                trainId, state.metaRevision, state.dimensionId, carMetas));
    }

    /**
     * Read-only extraction of a train's compact scalar motion snapshot and the set of L0
     * {@link RegionKey}s required for client-side on-track pose reconstruction.
     */
    public Optional<TrainMotionSnapshot> extractTrainMotionSnapshot(
            UUID trainId, boolean includeRouteEdges, boolean includeFallbackPoses) {
        if (trainId == null) return Optional.empty();
        ConsistTopology topo = consists.consist(trainId).orElse(null);
        ConsistState state = runtimes.get(trainId);
        if (topo == null || state == null) return Optional.empty();

        Solution sol = state.currentPlacement;
        double sumX = 0.0, sumY = 0.0, sumZ = 0.0;
        int carCount = 0;
        for (UUID cid : topo.orderedCarriages()) {
            BodyPose bp = resolveEffectiveBodyPose(topo, sol, cid);
            sumX += bp.position().x();
            sumY += bp.position().y();
            sumZ += bp.position().z();
            carCount++;
        }
        Point3 centerPos = carCount > 0
                ? new Point3(sumX / carCount, sumY / carCount, sumZ / carCount)
                : new Point3(0.0, 0.0, 0.0);

        boolean derailed = topo.derailState().isDerailed();
        RouteBinding binding = state.routeBinding;
        ActiveApproach approach = findApproachForTrain(trainId);
        boolean reversedInSharedApproach = approach != null
                && approach.reverseSecond
                && approach.trainB.equals(trainId);
        boolean onTrack = !derailed
                && !reversedInSharedApproach
                && binding != null
                && binding.network() != null
                && !binding.edges().isEmpty()
                && sol != null;

        Set<RegionKey> requiredRegions = new LinkedHashSet<>();
        long anchorEdgeId = 0L;
        boolean anchorForward = true;
        double anchorEdgeDistM = 0.0;
        List<TrainMotionProtocol.RouteEdgeRef> routeEdges = List.of();
        List<Float> bogeyOffsets = List.of();

        if (onTrack) {
            Double anchorDist = null;
            for (UUID cid : topo.orderedCarriages()) {
                CarriageDefinition def = topo.definitions().get(cid);
                if (def == null) continue;
                for (BogeyDefinition bd : def.bogeys()) {
                    BogeyPosition bp = sol.bogeyPositions().get(bd.id());
                    if (bp != null) {
                        anchorDist = bp.distance();
                        break;
                    }
                }
                if (anchorDist != null) break;
            }
            if (anchorDist == null) {
                onTrack = false;
            } else {
                TrackRoute route = binding.route();
                double clampedAnchor = MathClamp.clamp(anchorDist, route.minimumDistance(), route.maximumDistance());
                TrackRoute.Location loc = route.locate(clampedAnchor);
                int segIdx = loc.segmentIndex();
                DirectedEdge anchorDirected = binding.edges().get(segIdx);
                anchorEdgeId = anchorDirected.edgeId();
                anchorForward = anchorDirected.direction() == Direction.FORWARD;
                double segStart = route.segmentStart(segIdx);
                double segLen = route.segmentLength(segIdx);
                anchorEdgeDistM = MathClamp.clamp(clampedAnchor - segStart, 0.0, segLen);

                List<Float> offsets = new ArrayList<>();
                for (UUID cid : topo.orderedCarriages()) {
                    CarriageDefinition def = topo.definitions().get(cid);
                    if (def == null) continue;
                    for (BogeyDefinition bd : def.bogeys()) {
                        BogeyPosition bp = sol.bogeyPositions().get(bd.id());
                        offsets.add(bp != null ? (float) (bp.distance() - clampedAnchor) : 0.0f);
                    }
                }
                bogeyOffsets = offsets;

                if (state.cachedRequiredRegionsRouteRev == state.routeRevision && !state.cachedRequiredRegions.isEmpty()) {
                    requiredRegions = state.cachedRequiredRegions;
                } else {
                    Set<RegionKey> computedRegions = new LinkedHashSet<>();
                    TrackNetwork net = binding.network();
                    Id dim = net.dimension();
                    long netId = net.networkId();
                    for (DirectedEdge edge : binding.edges()) {
                        EdgeGeometry geom = net.graph().findGeometry(edge.edgeId()).orElse(null);
                        if (geom != null) {
                            collectEdgeRegions(dim, netId, geom, computedRegions);
                        }
                    }
                    Set<RegionKey> immutableRegions = Set.copyOf(computedRegions);
                    state.cachedRequiredRegions = immutableRegions;
                    state.cachedRequiredRegionsRouteRev = state.routeRevision;
                    requiredRegions = immutableRegions;
                }
                if (includeRouteEdges) {
                    List<TrainMotionProtocol.RouteEdgeRef> refs = new ArrayList<>(binding.edges().size());
                    for (DirectedEdge edge : binding.edges()) {
                        refs.add(new TrainMotionProtocol.RouteEdgeRef(
                                edge.edgeId(), edge.direction() == Direction.FORWARD));
                    }
                    routeEdges = refs;
                }
            }
        }

        double rawSpeed = state.lastSpeedMps;
        double rawAccel = state.lastAccelMps2;
        boolean stopped = Math.abs(rawSpeed) <= DefaultRailDynamicsSolver.STANDSTILL_EPSILON_MPS;
        float speedF = stopped ? 0.0f : (float) rawSpeed;
        float accelF = stopped ? 0.0f : (float) rawAccel;

        List<TrainMotionProtocol.FallbackCarriagePose> fallbackPoses = includeFallbackPoses
                ? buildFallbackPoses(topo, state, sol)
                : List.of();

        var entry = new TrainMotionProtocol.TrainMotionEntry(
                trainId,
                state.metaRevision,
                topo.derailState().status(),
                onTrack,
                stopped,
                speedF,
                accelF,
                anchorEdgeId,
                anchorForward,
                anchorEdgeDistM,
                state.routeRevision,
                routeEdges,
                bogeyOffsets,
                fallbackPoses);
        return Optional.of(new TrainMotionSnapshot(entry, requiredRegions, centerPos, state.dimensionId));
    }

    /** Returns the squared 3D distance from {@code point} to the nearest carriage in {@code trainId}. */
    public double minCarriageDistanceSq(UUID trainId, Point3 point) {
        if (trainId == null || point == null) return Double.POSITIVE_INFINITY;
        ConsistTopology topo = consists.consist(trainId).orElse(null);
        ConsistState state = runtimes.get(trainId);
        if (topo == null || state == null) return Double.POSITIVE_INFINITY;
        Solution sol = state.currentPlacement;
        double minSq = Double.POSITIVE_INFINITY;
        for (UUID cid : topo.orderedCarriages()) {
            BodyPose bp = resolveEffectiveBodyPose(topo, sol, cid);
            double dx = bp.position().x() - point.x();
            double dy = bp.position().y() - point.y();
            double dz = bp.position().z() - point.z();
            double distSq = dx * dx + dy * dy + dz * dz;
            if (distSq < minSq) minSq = distSq;
        }
        return minSq;
    }

    private List<TrainMotionProtocol.FallbackCarriagePose> buildFallbackPoses(
            ConsistTopology topo, ConsistState st, Solution sol) {
        boolean derailed = topo.derailState().isDerailed();
        List<TrainMotionProtocol.FallbackCarriagePose> cars = new ArrayList<>(topo.orderedCarriages().size());
        for (UUID cid : topo.orderedCarriages()) {
            CarriageDefinition def = topo.definitions().get(cid);
            BodyPose bp = resolveEffectiveBodyPose(topo, sol, cid);
            List<BogeyDefinition> bogeys = def == null ? List.of() : def.bogeys();
            boolean carReversed = isEffectiveCarriageReversed(topo, cid);
            List<TrainMotionProtocol.FallbackBogeyPose> fbBogeys = new ArrayList<>(bogeys.size());
            for (int bi = 0; bi < bogeys.size(); bi++) {
                BogeyDefinition bd = bogeys.get(bi);
                BogeyPosition bpos = sol == null ? null : sol.bogeyPositions().get(bd.id());
                Point3 rawMount = bd.mount().bodyPoint();
                if (derailed) {
                    // Exact Create derailment animation (Ref SnapshotBogeyAnimation.java:167-176)
                    double derailYaw = bp.yaw() + Math.toRadians(createDerailSkewDegrees(bd.id()));
                    TrackGeometry.Vector worldMount = bp.transform(rawMount);
                    double pivotY = bd.mount().trackPivot().y();
                    fbBogeys.add(new TrainMotionProtocol.FallbackBogeyPose(
                            bd.id(),
                            worldMount.x(), worldMount.y() - pivotY, worldMount.z(),
                            (float) -Math.sin(derailYaw), 0.0f, (float) -Math.cos(derailYaw),
                            0.0f, 1.0f, 0.0f,
                            0.0f));
                } else if (bpos != null) {
                    double tanSign = carReversed ? -1.0 : 1.0;
                    double bSpeed = st != null ? st.runtime.bogeySpeed(bd.id()) : 0.0;
                    double rpm = (bSpeed * tanSign) * 60.0 / (2.0 * Math.PI * bd.parameters().wheelRadiusM());
                    fbBogeys.add(new TrainMotionProtocol.FallbackBogeyPose(
                            bd.id(),
                            bpos.position().x(), bpos.position().y(), bpos.position().z(),
                            (float) (bpos.track().tangent().x() * tanSign),
                            (float) (bpos.track().tangent().y() * tanSign),
                            (float) (bpos.track().tangent().z() * tanSign),
                            (float) bpos.track().normal().x(),
                            (float) bpos.track().normal().y(),
                            (float) bpos.track().normal().z(),
                            (float) rpm));
                } else {
                    double tanSign = carReversed ? -1.0 : 1.0;
                    fbBogeys.add(new TrainMotionProtocol.FallbackBogeyPose(
                            bd.id(),
                            bp.position().x(), bp.position().y(), bp.position().z(),
                            0.0f, 0.0f, (float) (-1.0 * tanSign),
                            0.0f, 1.0f, 0.0f,
                            0.0f));
                }
            }
            cars.add(new TrainMotionProtocol.FallbackCarriagePose(
                    cid,
                    bp.position().x(), bp.position().y(), bp.position().z(),
                    (float) bp.yaw(), (float) bp.pitch(), (float) bp.roll(),
                    fbBogeys));
        }
        return cars;
    }

    private static void collectEdgeRegions(Id dim, long netId, EdgeGeometry geom, Set<RegionKey> out) {
        List<Point3> samples = geom.samples();
        for (int i = 0; i < samples.size(); i++) {
            Point3 p = samples.get(i);
            addRegionForPoint(dim, netId, p.x(), p.z(), out);
            if (i > 0) {
                Point3 prev = samples.get(i - 1);
                double span = Math.hypot(p.x() - prev.x(), p.z() - prev.z());
                if (span > 16.0) {
                    int steps = (int) Math.ceil(span / 16.0);
                    for (int s = 1; s < steps; s++) {
                        double t = (double) s / steps;
                        addRegionForPoint(dim, netId,
                                prev.x() + (p.x() - prev.x()) * t,
                                prev.z() + (p.z() - prev.z()) * t,
                                out);
                    }
                }
            }
        }
    }

    private static void addRegionForPoint(Id dim, long netId, double x, double z, Set<RegionKey> out) {
        int chunkX = (int) Math.floor(x / 16.0);
        int chunkZ = (int) Math.floor(z / 16.0);
        out.add(RegionKey.fromChunk(dim, netId, chunkX, chunkZ));
    }

    public static SupportFrame supportFrameFromBodyPose(BodyPose bp) {
        TrackGeometry.Vector vx = bp.rotate(new Point3(1, 0, 0));
        TrackGeometry.Vector vy = bp.rotate(new Point3(0, 1, 0));
        TrackGeometry.Vector vz = bp.rotate(new Point3(0, 0, 1));
        return new SupportFrame(
                new Vec(bp.position().x(), bp.position().y(), bp.position().z()),
                new Vec(vx.x(), vx.y(), vx.z()),
                new Vec(vy.x(), vy.y(), vy.z()),
                new Vec(vz.x(), vz.y(), vz.z()));
    }

    private void syncCarriageSpacesAndFrames(ConsistTopology topology, ConsistState state) {
        for (UUID cid : topology.orderedCarriages()) {
            BodyPose bp = resolveEffectiveBodyPose(topology, state.currentPlacement, cid);
            SupportFrame nextFrame = supportFrameFromBodyPose(bp);
            SupportFrame prev = currSupportFrames.put(cid, nextFrame);
            prevSupportFrames.put(cid, prev != null ? prev : nextFrame);

            consists.blockSpace(cid).ifPresent(space -> {
                willow.train.hexie.base.math.Quat q = willow.train.hexie.base.math.Quat.fromEulerYXZ(
                        bp.yaw(), bp.pitch(), bp.roll());
                space.updateWorldPose(new Pose(
                        new Vec(bp.position().x(), bp.position().y(), bp.position().z()),
                        new Quat(q.x(), q.y(), q.z(), q.w())));
                if (state.currentPlacement.bodyPoses().containsKey(cid)) {
                    Face forward = isEffectiveCarriageReversed(topology, cid) ? Face.SOUTH : Face.NORTH;
                    JanneyCouplingState.sync(cid, space, state.runtime, forward, tickIndex);
                }
            });
        }
    }

    private static boolean isCarriageReversed(ConsistTopology topology, UUID cid) {
        int idx = topology.orderedCarriages().indexOf(cid);
        return idx >= 0 && idx < topology.reversed().size() && Boolean.TRUE.equals(topology.reversed().get(idx));
    }

    private boolean isEffectiveCarriageReversed(ConsistTopology topology, UUID cid) {
        boolean reversed = isCarriageReversed(topology, cid);
        ActiveApproach active = findApproachForTrain(topology.trainId());
        if (active != null && active.reverseSecond
                && active.trainB.equals(topology.trainId())
                && topology.containsCarriage(cid)) {
            return !reversed;
        }
        return reversed;
    }

    /** Deterministic per-bogey Create derailment yaw skew in {@code [-30, +29]} degrees (never {@code 0}). */
    public static int createDerailSkewDegrees(UUID bogeyId) {
        int deg = Math.floorMod(bogeyId.hashCode(), 60) - 30;
        return deg == 0 ? 1 : deg;
    }

    private BodyPose resolveEffectiveBodyPose(ConsistTopology topology, Solution sol, UUID cid) {
        if (topology.derailState().isDerailed()) {
            DerailState.DerailedPose dp = topology.derailState().derailedCarriages().get(cid);
            if (dp != null) {
                if (isCarriageReversed(topology, cid)) {
                    return new BodyPose(new TrackGeometry.Vector(dp.position().x(), dp.position().y(), dp.position().z()),
                            dp.yaw() + Math.PI, -dp.pitch(), -dp.roll());
                }
                return new BodyPose(new TrackGeometry.Vector(dp.position().x(), dp.position().y(), dp.position().z()),
                        dp.yaw(), dp.pitch(), dp.roll());
            }
        }
        if (sol != null && sol.bodyPoses().containsKey(cid)) {
            BodyPose bp = sol.bodyPoses().get(cid);
            if (isEffectiveCarriageReversed(topology, cid)) {
                // R_y(yaw)*R_x(pitch)*R_z(roll)*R_y(PI) == R_y(yaw+PI)*R_x(-pitch)*R_z(-roll)
                return new BodyPose(bp.position(), bp.yaw() + Math.PI, -bp.pitch(), -bp.roll());
            }
            return bp;
        }
        return new BodyPose(new TrackGeometry.Vector(0, 0, 0), 0, 0, 0);
    }

    private boolean anyTrainPairWithinBroadphase() {
        Collection<ConsistTopology> all = consists.allConsists();
        int n = all.size();
        if (n < 2) return false;
        double[] cx = new double[n];
        double[] cy = new double[n];
        double[] cz = new double[n];
        double[] rad = new double[n];
        String[] dims = new String[n];
        int count = 0;
        for (ConsistTopology topo : all) {
            ConsistState st = runtimes.get(topo.trainId());
            if (st == null || topo.derailState().isDerailed()) continue;
            Solution sol = st.currentPlacement;
            if (sol == null || sol.bodyPoses().isEmpty()) continue;
            List<UUID> cars = topo.orderedCarriages();
            if (cars.isEmpty()) continue;
            BodyPose first = sol.bodyPoses().get(cars.get(0));
            BodyPose last = sol.bodyPoses().get(cars.get(cars.size() - 1));
            if (first == null || last == null) continue;
            double mx = 0.5 * (first.position().x() + last.position().x());
            double my = 0.5 * (first.position().y() + last.position().y());
            double mz = 0.5 * (first.position().z() + last.position().z());
            double halfSpan = 0.5 * Math.sqrt(
                    sq(first.position().x() - last.position().x())
                            + sq(first.position().y() - last.position().y())
                            + sq(first.position().z() - last.position().z()));
            double endPad = 24.0 + Math.abs(st.lastSpeedMps) * 0.15;
            cx[count] = mx;
            cy[count] = my;
            cz[count] = mz;
            rad[count] = halfSpan + endPad;
            dims[count] = st.dimensionId;
            count++;
        }
        for (int i = 0; i < count; i++) {
            for (int j = i + 1; j < count; j++) {
                if (!dims[i].equals(dims[j])) continue;
                double limit = rad[i] + rad[j] + 16.0;
                double dSq = sq(cx[i] - cx[j]) + sq(cy[i] - cy[j]) + sq(cz[i] - cz[j]);
                if (dSq <= limit * limit) {
                    return true;
                }
            }
        }
        return false;
    }

    private static double sq(double v) {
        return v * v;
    }

    private List<TrainCollisionHull> buildCollisionHulls() {
        List<TrainCollisionHull> hulls = new ArrayList<>();
        for (ConsistTopology topo : consists.allConsists()) {
            ConsistState st = runtimes.get(topo.trainId());
            if (st == null || topo.derailState().isDerailed()) continue;
            Solution sol = st.currentPlacement;
            List<TrainCollisionHull.CarriageSegment> segs = new ArrayList<>();
            List<Point3> bogeyPositions = new ArrayList<>();
            for (UUID cid : topo.orderedCarriages()) {
                CarriageDefinition def = topo.definitions().get(cid);
                BodyPose bp = sol.bodyPoses().get(cid);
                if (def == null || bp == null) continue;
                boolean rev = isEffectiveCarriageReversed(topo, cid);
                double leadExtent = rev ? def.rearExtent() : def.frontExtent();
                double trailExtent = rev ? def.frontExtent() : def.rearExtent();
                TrackGeometry.Vector lead = bp.transform(new Point3(0, 0, -leadExtent));
                TrackGeometry.Vector trail = bp.transform(new Point3(0, 0, trailExtent));
                segs.add(new TrainCollisionHull.CarriageSegment(
                        new Point3(lead.x(), lead.y(), lead.z()),
                        new Point3(trail.x(), trail.y(), trail.z())));
                for (BogeyDefinition bogey : def.bogeys()) {
                    BogeyPosition bpos = sol.bogeyPositions().get(bogey.id());
                    if (bpos != null) {
                        Vec wp = bpos.worldPosition();
                        bogeyPositions.add(new Point3(wp.x(), wp.y(), wp.z()));
                    }
                }
            }
            if (!segs.isEmpty() || !bogeyPositions.isEmpty()) {
                hulls.add(new TrainCollisionHull(topo.trainId(), st.dimensionId, topo.speedMps(), segs, bogeyPositions));
            }
        }
        return hulls;
    }
}
