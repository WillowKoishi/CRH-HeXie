package willow.train.hexie.compat.create.signal;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.GlobalRailwayManager;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.EdgePointType;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.simibubi.create.content.trains.schedule.Schedule;
import com.simibubi.create.content.trains.schedule.destination.DestinationInstruction;
import com.simibubi.create.content.trains.signal.SignalBlock;
import com.simibubi.create.content.trains.signal.SignalBoundary;
import com.simibubi.create.content.trains.signal.SignalEdgeGroup;
import com.simibubi.create.content.trains.signal.TrackEdgePoint;
import com.simibubi.create.content.trains.station.GlobalStation;
import willow.train.hexie.compat.create.shadow.CreateShadowTrainManager;
import willow.train.hexie.compat.create.shadow.CreateWaypointSupport;
import willow.train.hexie.compat.create.shadow.HexieShadowTrain;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import willow.train.hexie.compat.create.blocks.CreateSignalAspects;
import willow.train.hexie.compat.create.railx.RailxCompat;
import willow.train.hexie.compat.create.shadow.RailwaysCompat;
import willow.train.hexie.compat.create.track.CreateTrackGraphBridge;
import willow.train.hexie.compat.create.track.CreateTrackGraphBridge.CreateEdgeRef;
import willow.train.hexie.mc.neoforge1211.traincontrol.NeoForgeCabBridge;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.running.dynamics.RouteBinding;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.track.engine.Direction;
import willow.train.hexie.track.engine.Id;
import willow.train.hexie.track.engine.SignalAnchor;
import willow.train.hexie.track.graph.TrackNetwork;
import willow.train.hexie.track.graph.TrackRoute;
import willow.train.hexie.track.spi.SignalAnchorFeed;
import willow.train.hexie.track.spi.StationDirectoryFeed;
import willow.train.hexie.track.spi.StationDirectoryFeed.DoorSide;
import willow.train.hexie.track.spi.StationDirectoryFeed.StationAnchor;
import willow.train.hexie.traincontrol.cab.CtcsProfile;
import willow.train.hexie.traincontrol.cab.DmiState;
import willow.train.hexie.traincontrol.cab.StationStopControl;
import willow.train.hexie.traincontrol.cab.TrainControl;
import willow.train.hexie.traincontrol.ctcs2.CtcsControl;
import willow.train.hexie.traincontrol.spi.ExternalDispatchFeed;

/**
 * Pure SPI signal &amp; station dispatch bridge synchronizing Create {@link SignalBoundary} and
 * {@link GlobalStation} edge points into HeXie's {@link SignalAnchorFeed} / {@link StationDirectoryFeed},
 * and supplying live {@link ExternalDispatchFeed.RouteObservation} snapshots for trains running on
 * Create track routes.
 *
 * <p>Returns {@code null} from {@link #observe(UUID, int)} whenever a train's active route contains
 * no Create edges, allowing HeXie's default {@code Z1SignalRouteObserver} to run untouched.</p>
 */
public final class CreateSignalDispatchBridge implements ExternalDispatchFeed {
    private static final Id CREATE_SIGNAL_SYSTEM_ID = new Id("create", "signal");
    private static final long SIGNAL_ID_TAG_MASK = 0xFF00_0000_0000_0000L;
    private static final long CREATE_SIGNAL_ANCHOR_TAG = 0x7A00_0000_0000_0000L;
    private static final long SIGNAL_SEED = 0x9E37_79B9_7F4A_7C15L ^ 0x4352_4541_5445_5347L;

    private static final int DIGEST_CHECK_INTERVAL_TICKS = 20;
    private static final double MAX_LOOKAHEAD_METERS = 16000.0;

    private static final CreateSignalDispatchBridge INSTANCE = new CreateSignalDispatchBridge();
    private static final AtomicBoolean REGISTERED = new AtomicBoolean(false);

    private static final Map<String, Map<Long, SignalAnchor>> SYNCED_SIGNALS_BY_DIM = new ConcurrentHashMap<>();
    private static final Map<String, Map<String, StationAnchor>> SYNCED_STATIONS_BY_DIM = new ConcurrentHashMap<>();

    private record DirectedLookaheadKey(
            UUID trainId, long tailEdgeId, Direction tailDir, int lookaheadSteer, long trackGen, long netTopoRev) {}
    private record CachedLookaheadEdge(
            DirectedEdge edge, double lengthM, double startOffsetFromTailM, boolean hasPoints) {}
    private record CachedLookaheadChain(
            DirectedLookaheadKey key,
            List<CachedLookaheadEdge> edges,
            List<CachedLookaheadEdge> pointEdges,
            double totalLengthM) {}
    private static final Map<UUID, CachedLookaheadChain> MANUAL_LOOKAHEAD_CACHE =
            new ConcurrentHashMap<>();

    private record WaypointPreviewKey(
            int scheduleIdentity, int currentEntry, UUID destId, long trackGen) {}
    private static final Map<UUID, Map.Entry<WaypointPreviewKey, CreateWaypointSupport.Preview>> WAYPOINT_PREVIEW_CACHE =
            new ConcurrentHashMap<>();
    private static final Map<UUID, Long> LAST_WAYSIDE_PUBLISH_SIG = new ConcurrentHashMap<>();

    private static int tickCounter = 0;
    private static long lastTrackSyncGen = Long.MIN_VALUE;
    private static int lastRailwaysVersion = Integer.MIN_VALUE;
    private static long lastPointsDigest = Long.MIN_VALUE;

    private record AheadSignal(
            String id,
            UUID boundaryId,
            boolean primary,
            double aheadM,
            double sOnRoute,
            boolean blocked,
            boolean linked) {}

    private CreateSignalDispatchBridge() {}

    public static double firstStopOnEdge(UUID trainId, String dimension, DirectedEdge edge,
                                         double length, double from, double to) {
        var ref = CreateTrackGraphBridge.lookupEdge(dimension, edge.edgeId()).orElse(null);
        if (ref == null || ref.edge().getEdgeData() == null) return Double.NaN;
        var points = ref.edge().getEdgeData().getPoints();
        if (points.isEmpty()) return Double.NaN;
        boolean forward = edge.direction() == Direction.FORWARD;
        var entering = forward ? ref.to() : ref.from();
        var leaving = forward ? ref.from() : ref.to();
        double nearest = Double.POSITIVE_INFINITY;
        for (TrackEdgePoint point : points) {
            double s = pointArcLengthOnHexieEdge(ref, length, point);
            double distance = forward ? s : length - s;
            if (distance < from - 1e-7 || distance > to || distance >= nearest) continue;
            if (RailwaysCompat.buffer(point)
                    || (point instanceof SignalBoundary signal && signal.canNavigateVia(entering)
                        && CreateShadowTrainManager.shadowTrain(trainId).map(t -> t.strictSignals).orElse(false)
                        && isSignalBlocked(Create.RAILWAYS, signal, entering, leaving, trainId))) {
                nearest = Math.max(from, distance);
            }
        }
        return Double.isFinite(nearest) ? nearest : Double.NaN;
    }

    private static AheadSignal buffer(TrackEdgePoint point, double distance) {
        return new AheadSignal("railways:buffer/" + point.id, point.id, false, distance, Double.NaN, true, false);
    }

    /** Registers Create signal/station periodic sync and installs this {@link ExternalDispatchFeed} (idempotent). */
    public static void register() {
        if (!REGISTERED.compareAndSet(false, true)) {
            return;
        }
        NeoForgeCabBridge.setExternalDispatchFeed(INSTANCE);
        NeoForge.EVENT_BUS.addListener(CreateSignalDispatchBridge::onServerTickPost);
        NeoForge.EVENT_BUS.addListener(CreateSignalDispatchBridge::onServerStopping);
    }

    private static void onServerTickPost(ServerTickEvent.Post event) {
        GlobalRailwayManager railways = Create.RAILWAYS;
        if (railways == null || railways.trackNetworks == null) {
            return;
        }
        tickCounter++;
        long trackGen = CreateTrackGraphBridge.syncGeneration();
        int railwaysVer = railways.version;
        boolean fastChanged = trackGen != lastTrackSyncGen || railwaysVer != lastRailwaysVersion;
        if (!fastChanged && lastPointsDigest != Long.MIN_VALUE && (tickCounter % DIGEST_CHECK_INTERVAL_TICKS) != 0) {
            return;
        }
        long digest = computePointsDigest(railways);
        if (!fastChanged && digest == lastPointsDigest) {
            return;
        }
        lastTrackSyncGen = trackGen;
        lastRailwaysVersion = railwaysVer;
        lastPointsDigest = digest;
        syncAllDimensions(event.getServer());
    }

    private static long computePointsDigest(GlobalRailwayManager railways) {
        long h = 1469598103934665603L;
        for (TrackGraph graph : railways.trackNetworks.values()) {
            if (graph == null || graph.isEmpty()) continue;
            long gh = graph.id.getMostSignificantBits() ^ graph.id.getLeastSignificantBits();
            int sigCount = graph.getPoints(EdgePointType.SIGNAL).size();
            int stCount = graph.getPoints(EdgePointType.STATION).size();
            h += (gh * 31L) ^ (((long) sigCount) << 32) ^ (stCount & 0xFFFFFFFFL);
        }
        return h;
    }

    private static void onServerStopping(ServerStoppingEvent event) {
        SYNCED_SIGNALS_BY_DIM.clear();
        SYNCED_STATIONS_BY_DIM.clear();
        MANUAL_LOOKAHEAD_CACHE.clear();
        WAYPOINT_PREVIEW_CACHE.clear();
        LAST_WAYSIDE_PUBLISH_SIG.clear();
        tickCounter = 0;
        lastTrackSyncGen = Long.MIN_VALUE;
        lastRailwaysVersion = Integer.MIN_VALUE;
        lastPointsDigest = Long.MIN_VALUE;
    }

    private static void syncAllDimensions(MinecraftServer server) {
        GlobalRailwayManager railways = Create.RAILWAYS;
        if (server == null || railways == null || railways.trackNetworks == null) {
            return;
        }
        Map<String, ServerLevel> loadedLevels = new LinkedHashMap<>();
        for (ServerLevel level : server.getAllLevels()) {
            loadedLevels.put(level.dimension().location().toString(), level);
        }
        if (loadedLevels.isEmpty()) {
            return;
        }

        Map<String, Map<Long, SignalAnchor>> desiredSignals = new LinkedHashMap<>();
        Map<String, Map<String, StationAnchor>> desiredStations = new LinkedHashMap<>();
        for (String dim : loadedLevels.keySet()) {
            desiredSignals.put(dim, new LinkedHashMap<>());
            desiredStations.put(dim, new LinkedHashMap<>());
        }

        for (TrackGraph graph : railways.trackNetworks.values()) {
            if (graph == null || graph.isEmpty()) {
                continue;
            }
            collectSignals(graph, loadedLevels, desiredSignals);
            collectStations(graph, loadedLevels, desiredStations);
        }

        for (String dim : loadedLevels.keySet()) {
            reconcileSignals(dim, desiredSignals.get(dim));
            reconcileStations(dim, desiredStations.get(dim));
        }
    }

    private static void collectSignals(
            TrackGraph graph,
            Map<String, ServerLevel> loadedLevels,
            Map<String, Map<Long, SignalAnchor>> desiredSignals) {
        for (SignalBoundary signal : graph.getPoints(EdgePointType.SIGNAL)) {
            if (signal == null || signal.edgeLocation == null) {
                continue;
            }
            TrackNode nodeA = graph.locateNode(signal.edgeLocation.getFirst());
            TrackNode nodeB = graph.locateNode(signal.edgeLocation.getSecond());
            if (nodeA == null || nodeB == null) {
                continue;
            }
            ResourceKey<Level> dimKey = nodeA.getLocation().getDimension();
            if (dimKey == null || !dimKey.equals(nodeB.getLocation().getDimension())) {
                continue;
            }
            String dim = dimKey.location().toString();
            if (!loadedLevels.containsKey(dim)) {
                continue;
            }
            Optional<Long> edgeIdOpt = CreateTrackGraphBridge.lookupHexieEdgeId(dim, nodeA, nodeB);
            if (edgeIdOpt.isEmpty()) {
                continue;
            }
            long hexieEdgeId = edgeIdOpt.get();
            Optional<CreateEdgeRef> refOpt = CreateTrackGraphBridge.lookupEdge(dim, hexieEdgeId);
            if (refOpt.isEmpty()) {
                continue;
            }
            CreateEdgeRef ref = refOpt.get();
            double sM = pointArcLengthOnHexieEdge(dim, hexieEdgeId, ref, signal);
            Map<Long, SignalAnchor> out = desiredSignals.get(dim);
            if (signal.canNavigateVia(ref.to())) {
                long sigId = packSignalAnchorId(signal.id, Direction.FORWARD);
                out.put(sigId, new SignalAnchor(sigId, CREATE_SIGNAL_SYSTEM_ID, hexieEdgeId, sM, Direction.FORWARD));
            }
            if (signal.canNavigateVia(ref.from())) {
                long sigId = packSignalAnchorId(signal.id, Direction.BACKWARD);
                out.put(sigId, new SignalAnchor(sigId, CREATE_SIGNAL_SYSTEM_ID, hexieEdgeId, sM, Direction.BACKWARD));
            }
        }
    }

    private static void collectStations(
            TrackGraph graph,
            Map<String, ServerLevel> loadedLevels,
            Map<String, Map<String, StationAnchor>> desiredStations) {
        for (GlobalStation station : graph.getPoints(EdgePointType.STATION)) {
            if (station == null || station.id == null || station.edgeLocation == null) {
                continue;
            }
            TrackNode nodeA = graph.locateNode(station.edgeLocation.getFirst());
            TrackNode nodeB = graph.locateNode(station.edgeLocation.getSecond());
            if (nodeA == null || nodeB == null) {
                continue;
            }
            ResourceKey<Level> dimKey = nodeA.getLocation().getDimension();
            if (dimKey == null || !dimKey.equals(nodeB.getLocation().getDimension())) {
                continue;
            }
            String dim = dimKey.location().toString();
            if (!loadedLevels.containsKey(dim)) {
                continue;
            }
            Optional<Long> edgeIdOpt = CreateTrackGraphBridge.lookupHexieEdgeId(dim, nodeA, nodeB);
            if (edgeIdOpt.isEmpty()) {
                continue;
            }
            long hexieEdgeId = edgeIdOpt.get();
            Optional<CreateEdgeRef> refOpt = CreateTrackGraphBridge.lookupEdge(dim, hexieEdgeId);
            if (refOpt.isEmpty()) {
                continue;
            }
            CreateEdgeRef ref = refOpt.get();
            double sM = pointArcLengthOnHexieEdge(dim, hexieEdgeId, ref, station);
            Direction facing = station.isPrimary(ref.to()) ? Direction.FORWARD : Direction.BACKWARD;
            String stationId = "create:" + station.id;
            String displayName = station.name != null ? station.name : "";
            desiredStations.get(dim).put(
                    stationId,
                    new StationAnchor(stationId, displayName, "", Set.of(), hexieEdgeId, sM, sM, sM, facing, DoorSide.BOTH));
        }
    }

    private static void reconcileSignals(String dim, Map<Long, SignalAnchor> desired) {
        SignalAnchorFeed feed = NeoForgeHexieServerState.signalAnchorFeed(dim);
        if (feed == null) {
            return;
        }
        Map<Long, SignalAnchor> synced = SYNCED_SIGNALS_BY_DIM.computeIfAbsent(dim, k -> new ConcurrentHashMap<>());
        List<Long> removed = new ArrayList<>();
        for (Long id : synced.keySet()) {
            if (!desired.containsKey(id)) {
                removed.add(id);
            }
        }
        if (!removed.isEmpty()) {
            for (Long id : removed) {
                synced.remove(id);
            }
            feed.removeSignalAnchors(removed);
        }
        List<SignalAnchor> updated = new ArrayList<>();
        for (Map.Entry<Long, SignalAnchor> entry : desired.entrySet()) {
            SignalAnchor prev = synced.get(entry.getKey());
            if (!entry.getValue().equals(prev)) {
                synced.put(entry.getKey(), entry.getValue());
                updated.add(entry.getValue());
            }
        }
        if (!updated.isEmpty()) {
            feed.updateSignalAnchors(updated);
        }
    }

    private static void reconcileStations(String dim, Map<String, StationAnchor> desired) {
        StationDirectoryFeed feed = NeoForgeHexieServerState.stationDirectoryFeed(dim);
        if (feed == null) {
            return;
        }
        Map<String, StationAnchor> synced = SYNCED_STATIONS_BY_DIM.computeIfAbsent(dim, k -> new ConcurrentHashMap<>());
        List<String> removed = new ArrayList<>();
        for (String id : synced.keySet()) {
            if (!desired.containsKey(id)) {
                removed.add(id);
            }
        }
        if (!removed.isEmpty()) {
            for (String id : removed) {
                synced.remove(id);
            }
            feed.removeStations(removed);
        }
        List<StationAnchor> updated = new ArrayList<>();
        for (Map.Entry<String, StationAnchor> entry : desired.entrySet()) {
            StationAnchor prev = synced.get(entry.getKey());
            if (!entry.getValue().equals(prev)) {
                synced.put(entry.getKey(), entry.getValue());
                updated.add(entry.getValue());
            }
        }
        if (!updated.isEmpty()) {
            feed.updateStations(updated);
        }
    }

    @Override
    public RouteObservation observe(UUID trainId, int cabDirection) {
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null || trainId == null) {
            return null;
        }
        Optional<TrainSimulationWorld.ConsistState> stateOpt = sim.runtimeState(trainId);
        if (stateOpt.isEmpty()) {
            return null;
        }
        TrainSimulationWorld.ConsistState state = stateOpt.get();
        RouteBinding binding = state.routeBinding();
        if (binding == null || binding.edges().isEmpty()) {
            return null;
        }
        List<DirectedEdge> routeEdges = binding.edges();
        double headM = state.headDistanceM(cabDirection);
        RouteBinding.Section section = binding.sectionAt(headM, cabDirection, CreateTrackGraphBridge::isCreateEdge);
        if (section == null) return null;

        GlobalRailwayManager railways = Create.RAILWAYS;
        TrackRoute route = binding.route();
        String dim = CreateTrackGraphBridge.normalizeDimension(state.dimensionId());
        Direction travel = cabDirection < 0 ? Direction.BACKWARD : Direction.FORWARD;

        // If this consist has an active passive HexieShadowTrain with a Create schedule or station
        // approach navigation, observe along Create's live Navigation / Waypoint preview so
        // AutomaticTrainControl, DMI, wayside CTCS2 lamps, and Steam 'n' Rails waypoints stay 100% aligned.
        Optional<HexieShadowTrain> shadowOpt = CreateShadowTrainManager.shadowTrain(trainId);
        if (shadowOpt.isPresent()) {
            HexieShadowTrain shadow = shadowOpt.get();
            boolean hasActiveAutoOrApproach = !shadow.cabConflict
                    && !shadow.timetableConflict
                    && (!shadow.hasEnabledHexieCab || shadow.hasConsoleConductor)
                    && (shadow.navigation.destination != null
                            || shadow.runtime.getSchedule() != null
                            || shadow.waypointTransitionActive
                            || shadow.stationStop.state().waitingForDeparture());
            if (hasActiveAutoOrApproach && shadow.graph != null && !shadow.carriages.isEmpty()) {
                RouteObservation shadowObs = observeShadowNavigation(sim, dim, trainId, shadow, cabDirection);
                if (shadowObs != null) {
                    return shadowObs;
                }
            }
        }

        // Single-pass collection of other HeXie consists' edge occupancy & route coordinates (eliminates 2x O(T*B) scan).
        OtherTrainOccupancy otherOcc = collectOtherTrainOccupancy(sim, state, route, routeEdges);
        List<Double> otherHexieCoords = otherOcc.routeCoords();
        Set<Long> otherOccupiedEdgeIds = otherOcc.occupiedEdgeIds();

        // Never extend a Create preview past a known change of railway backend.
        boolean forward = travel == Direction.FORWARD;
        int step = forward ? 1 : -1;
        int tailIndex = forward ? section.last() : section.first();
        double sectionEndM = route.segmentStart(tailIndex) + (forward ? route.segmentLength(tailIndex) : 0.0);
        double boundAheadDistM = Math.abs(sectionEndM - headM);
        TrackNetwork net = binding.network();
        int lookaheadSteer = step * state.manualSteer();
        boolean canExtend = forward ? tailIndex == routeEdges.size() - 1 : tailIndex == 0;
        DirectedEdge lookaheadTail = forward ? routeEdges.get(tailIndex) : routeEdges.get(tailIndex).reverse();

        List<AheadSignal> aheadSignals = new ArrayList<>();
        GlobalStation proximityStation = null;
        double proximitySignedDistM = Double.POSITIVE_INFINITY;
        boolean hitBlocked = false;

        // 1. Scan bound route edges first; terminate immediately upon hitting a blocked signal.
        for (int i = section.head(); i != tailIndex + step && !hitBlocked; i += step) {
            DirectedEdge de = forward ? routeEdges.get(i) : routeEdges.get(i).reverse();
            double edgeLen = route.segmentLength(i);
            double baseAheadM = forward ? route.segmentStart(i) - headM : headM - route.segmentStart(i) - edgeLen;
            if (baseAheadM > MAX_LOOKAHEAD_METERS) break;
            Optional<CreateEdgeRef> refOpt = CreateTrackGraphBridge.lookupEdge(dim, de.edgeId());
            if (refOpt.isEmpty()) continue;
            CreateEdgeRef ref = refOpt.get();
            TrackNode enteringNode = (de.direction() == Direction.FORWARD) ? ref.to() : ref.from();
            TrackNode leavingNode = (de.direction() == Direction.FORWARD) ? ref.from() : ref.to();
            var edgeData = ref.edge().getEdgeData();
            if (edgeData == null) continue;
            var points = edgeData.getPoints();
            if (points.isEmpty()) continue;

            List<AheadSignal> edgeSignals = null;
            for (TrackEdgePoint pt : points) {
                double sOnEdge = pointArcLengthOnHexieEdge(ref, edgeLen, pt);
                double offsetAlongTravel = (de.direction() == Direction.FORWARD) ? sOnEdge : (edgeLen - sOnEdge);
                double aheadM = baseAheadM + offsetAlongTravel;

                if (RailwaysCompat.buffer(pt) && aheadM >= 0 && aheadM <= MAX_LOOKAHEAD_METERS) {
                    if (edgeSignals == null) edgeSignals = new ArrayList<>(4);
                    edgeSignals.add(buffer(pt, aheadM));
                } else if (pt instanceof SignalBoundary signal && signal.canNavigateVia(enteringNode)) {
                    boolean primary = signal.isPrimary(enteringNode);
                    if (signal.blockEntities.get(primary).isEmpty()) continue;
                    if (aheadM >= 0.0 && aheadM <= MAX_LOOKAHEAD_METERS) {
                        boolean blocked = isSignalBlocked(railways, signal, enteringNode, leavingNode, trainId);
                        boolean linked = signal.types.get(primary) == SignalBlock.SignalType.CROSS_SIGNAL;
                        UUID groupId = signal.getGroup(enteringNode);
                        String secId = groupId != null ? groupId.toString() : signal.id.toString();
                        double sOnRoute = travel == Direction.FORWARD ? (headM + aheadM) : (headM - aheadM);
                        if (edgeSignals == null) edgeSignals = new ArrayList<>(4);
                        edgeSignals.add(new AheadSignal(secId, signal.id, primary, aheadM, sOnRoute, blocked, linked));
                    }
                } else if (pt instanceof GlobalStation station && station.canApproachFrom(enteringNode)) {
                    if (Math.abs(aheadM) <= StationStopControl.ARRIVAL_DISTANCE_M
                            && Math.abs(aheadM) < Math.abs(proximitySignedDistM)) {
                        proximitySignedDistM = aheadM;
                        proximityStation = station;
                    }
                }
            }
            if (edgeSignals != null) {
                if (edgeSignals.size() > 1) {
                    edgeSignals.sort(Comparator.comparingDouble(AheadSignal::aheadM));
                }
                for (AheadSignal sig : edgeSignals) {
                    aheadSignals.add(sig);
                    if (sig.blocked()) {
                        hitBlocked = true;
                        break;
                    }
                }
            }
        }

        // 2. Rolling incremental directed lookahead chain + sparse point-edge index beyond bound route window:
        //    - Slides forward incrementally when the train crosses 1+ edges instead of re-walking 16,000 m;
        //    - Scans ONLY edges that actually host Create TrackEdgePoints (~5-20 edges) instead of 1,000+ empty edges,
        //      while ALWAYS evaluating live signal/train occupancy on every observation!
        if (!hitBlocked && net != null && canExtend && boundAheadDistM < MAX_LOOKAHEAD_METERS) {
            Set<Long> visitedEdgeIds = new HashSet<>();
            for (int i = section.first(); i <= section.last(); i++) visitedEdgeIds.add(routeEdges.get(i).edgeId());
            long trackGen = CreateTrackGraphBridge.syncGeneration();
            long netTopoRev = net.topologyRevision();
            DirectedLookaheadKey laKey = new DirectedLookaheadKey(
                    trainId, lookaheadTail.edgeId(), lookaheadTail.direction(),
                    lookaheadSteer, trackGen, netTopoRev);
            double neededWalkM = Math.max(0.0, MAX_LOOKAHEAD_METERS - boundAheadDistM);
            CachedLookaheadChain chainObj = resolveOrExtendLookaheadChain(
                    dim, net, trainId, lookaheadTail, lookaheadSteer, trackGen, netTopoRev, laKey, neededWalkM);

            List<CachedLookaheadEdge> pointEdges = chainObj.pointEdges();
            for (int ci = 0, csz = pointEdges.size(); ci < csz && !hitBlocked; ci++) {
                CachedLookaheadEdge item = pointEdges.get(ci);
                double baseAheadM = boundAheadDistM + item.startOffsetFromTailM();
                if (baseAheadM >= MAX_LOOKAHEAD_METERS) break;
                DirectedEdge de = item.edge();
                if (visitedEdgeIds.contains(de.edgeId())) break;
                double edgeLen = item.lengthM();

                Optional<CreateEdgeRef> refOpt = CreateTrackGraphBridge.lookupEdge(dim, de.edgeId());
                if (refOpt.isEmpty()) continue;
                CreateEdgeRef ref = refOpt.get();
                var edgeData = ref.edge().getEdgeData();
                if (edgeData == null) continue;
                var points = edgeData.getPoints();
                if (points.isEmpty()) continue;

                TrackNode enteringNode = (de.direction() == Direction.FORWARD) ? ref.to() : ref.from();
                TrackNode leavingNode = (de.direction() == Direction.FORWARD) ? ref.from() : ref.to();
                boolean edgeOccupiedByOther = otherOccupiedEdgeIds.contains(de.edgeId());
                List<AheadSignal> edgeSignals = null;
                for (TrackEdgePoint pt : points) {
                    if (RailwaysCompat.buffer(pt)) {
                        double s = pointArcLengthOnHexieEdge(ref, edgeLen, pt);
                        double distance = baseAheadM + (de.direction() == Direction.FORWARD ? s : edgeLen - s);
                        if (distance >= 0 && distance <= MAX_LOOKAHEAD_METERS) {
                            if (edgeSignals == null) edgeSignals = new ArrayList<>(4);
                            edgeSignals.add(buffer(pt, distance));
                        }
                        continue;
                    }
                    if (!(pt instanceof SignalBoundary signal) || !signal.canNavigateVia(enteringNode)) continue;
                    boolean primary = signal.isPrimary(enteringNode);
                    if (signal.blockEntities.get(primary).isEmpty()) continue;
                    double sOnEdge = pointArcLengthOnHexieEdge(ref, edgeLen, pt);
                    double offsetAlongTravel = (de.direction() == Direction.FORWARD) ? sOnEdge : (edgeLen - sOnEdge);
                    double aheadM = baseAheadM + offsetAlongTravel;
                    if (aheadM >= 0.0 && aheadM <= MAX_LOOKAHEAD_METERS) {
                        boolean blocked = edgeOccupiedByOther
                                || isSignalBlocked(railways, signal, enteringNode, leavingNode, trainId);
                        boolean linked = signal.types.get(primary) == SignalBlock.SignalType.CROSS_SIGNAL;
                        UUID groupId = signal.getGroup(enteringNode);
                        String secId = groupId != null ? groupId.toString() : signal.id.toString();
                        if (edgeSignals == null) edgeSignals = new ArrayList<>(4);
                        edgeSignals.add(new AheadSignal(secId, signal.id, primary, aheadM, Double.NaN, blocked, linked));
                    }
                }
                if (edgeSignals != null) {
                    if (edgeSignals.size() > 1) {
                        edgeSignals.sort(Comparator.comparingDouble(AheadSignal::aheadM));
                    }
                    for (AheadSignal sig : edgeSignals) {
                        aheadSignals.add(sig);
                        if (sig.blocked()) {
                            hitBlocked = true;
                            break;
                        }
                    }
                }
            }
        }

        List<CtcsControl.Section> sections = new ArrayList<>(aheadSignals.size());
        for (int k = 0; k < aheadSignals.size(); k++) {
            AheadSignal sig = aheadSignals.get(k);
            boolean blocked = sig.blocked();
            if (!blocked && !otherHexieCoords.isEmpty() && Double.isFinite(sig.sOnRoute())) {
                double blockStart = sig.sOnRoute();
                double blockEnd = (k + 1 < aheadSignals.size() && Double.isFinite(aheadSignals.get(k + 1).sOnRoute()))
                        ? aheadSignals.get(k + 1).sOnRoute()
                        : sectionEndM;
                blocked = isIntervalOccupied(otherHexieCoords, travel, blockStart, blockEnd, k + 1 < aheadSignals.size());
            }
            sections.add(new CtcsControl.Section(
                    sig.id(),
                    sig.aheadM(),
                    blocked ? CtcsControl.Occupancy.BLOCKED : CtcsControl.Occupancy.CLEAR,
                    sig.linked()));
            if (blocked) {
                hitBlocked = true;
                break;
            }
        }

        // Publish decoded CTCS2 signal aspects to Create wayside semaphores / HeXie signal blocks
        // (verbatim H:\hexie CreateDmiRouteSource.java:150-154).
        publishWaysideAspects(dim, trainId, aheadSignals, sections);

        // Verbatim H:\hexie CreateDmiRouteSource:
        // - Without an active timetable/schedule, NEVER fabricate a stationTarget (0 km/h stop target).
        // - NEVER fabricate trainNumber ("Gxxxx"), clock, or kilometerMarker ("K0+xxx") — unsupplied
        //   DMI cells must remain empty.
        StationStopControl.StationObservation stationObs = null;
        if (proximityStation != null && proximityStation.id != null) {
            stationObs = new StationStopControl.StationObservation(
                    proximityStation.id.toString(),
                    proximityStation.name != null ? proximityStation.name : "",
                    proximitySignedDistM);
        }

        double ctcsLineLimitKmh = TrainControl.LINE_SPEED_LIMIT_KMH;
        if (shadowOpt.isPresent()) {
            HexieShadowTrain shadow = shadowOpt.get();
            if (shadow.runtime.getSchedule() != null && shadow.effectiveThrottle < 0.999) {
                ctcsLineLimitKmh = CreateShadowTrainManager.cachedSpeedLimitKmh(trainId, shadow, sim);
            }
        }

        boolean timetableConflict = shadowOpt.map(s -> s.timetableConflict).orElse(false);
        return new RouteObservation(
                null,
                "",
                timetableConflict ? "Create / 多时刻表冲突" : (hitBlocked ? "Create / 前方待信号" : "Create"),
                "",
                "",
                "",
                sections,
                List.of(),
                false,
                false,
                !timetableConflict,
                stationObs,
                true, // CEE adjusts per-carriage wheel power. Base traction stays available.
                ctcsLineLimitKmh);
    }

    /**
     * Observes upcoming Create signals, scheduled stopping station, and Steam 'n' Rails waypoints
     * along {@link HexieShadowTrain}'s live {@code Navigation} / {@code ScheduleRuntime}.
     * Never fabricates a station target when no schedule or explicit approach destination is active.
     */
    private static RouteObservation observeShadowNavigation(
            TrainSimulationWorld sim, String dim, UUID trainId, HexieShadowTrain shadow, int cabDirection) {
        GlobalRailwayManager railways = Create.RAILWAYS;
        Schedule schedule = shadow.runtime.getSchedule();
        GlobalStation destination = shadow.navigation.destination;
        boolean waypoint = schedule != null && CreateWaypointSupport.currentInstruction(shadow);
        CreateWaypointSupport.Preview wpPreview = null;
        if (waypoint) {
            WaypointPreviewKey wpKey = new WaypointPreviewKey(
                    System.identityHashCode(schedule),
                    shadow.runtime.currentEntry,
                    destination != null ? destination.id : null,
                    CreateTrackGraphBridge.syncGeneration());
            var cachedWp = WAYPOINT_PREVIEW_CACHE.get(trainId);
            if (cachedWp != null && cachedWp.getKey().equals(wpKey)) {
                wpPreview = cachedWp.getValue();
            } else {
                wpPreview = CreateWaypointSupport.preview(shadow);
                if (wpPreview != null) {
                    WAYPOINT_PREVIEW_CACHE.put(trainId, Map.entry(wpKey, wpPreview));
                } else {
                    WAYPOINT_PREVIEW_CACHE.remove(trainId);
                }
            }
        } else {
            WAYPOINT_PREVIEW_CACHE.remove(trainId);
        }

        String stationLabel = "";
        if (schedule != null && shadow.runtime.currentEntry >= 0 && shadow.runtime.currentEntry < schedule.entries.size()
                && schedule.entries.get(shadow.runtime.currentEntry).instruction instanceof DestinationInstruction di) {
            stationLabel = di.getFilter();
        }
        if (waypoint) {
            stationLabel = (wpPreview != null && wpPreview.station() != null)
                    ? wpPreview.station().name
                    : CreateWaypointSupport.nextStationLabel(shadow);
        } else if (destination != null && destination.name != null) {
            stationLabel = destination.name;
        }

        boolean forward = destination != null
                ? !shadow.navigation.destinationBehindTrain
                : (cabDirection >= 0);
        TravellingPoint startPoint = forward
                ? shadow.carriages.getFirst().getLeadingPoint()
                : shadow.carriages.getLast().getTrailingPoint();
        if (startPoint == null || startPoint.edge == null) {
            return null;
        }

        List<AheadSignal> aheadSignals = new ArrayList<>();
        DmiState.Target[] stationTarget = {null};
        boolean[] hitBlocked = {false};
        GlobalStation stopMatch = waypoint
                ? (wpPreview != null ? wpPreview.station() : null)
                : destination;

        TravellingPoint.IEdgePointListener listener = (distance, event) -> {
            if (distance > MAX_LOOKAHEAD_METERS) return true;
            TrackEdgePoint edgePoint = event.getFirst();
            TrackNode entering = event.getSecond().getSecond();
            TrackNode leaving = event.getSecond().getFirst();
            if (edgePoint instanceof GlobalStation st && stationTarget[0] == null
                    && st.canApproachFrom(entering)
                    && stopMatch != null && st == stopMatch) {
                stationTarget[0] = new DmiState.Target(
                        DmiState.TargetKind.STATION,
                        st.name != null ? st.name : "",
                        distance,
                        0.0);
            }
            if (RailwaysCompat.buffer(edgePoint)) {
                aheadSignals.add(buffer(edgePoint, distance));
                hitBlocked[0] = true;
                return true;
            }
            if (edgePoint instanceof SignalBoundary sig && !hitBlocked[0] && sig.canNavigateVia(entering)) {
                boolean primary = sig.isPrimary(entering);
                if (!sig.blockEntities.get(primary).isEmpty()) {
                    boolean blocked = isSignalBlocked(railways, sig, entering, leaving, trainId);
                    boolean linked = sig.types.get(primary) == SignalBlock.SignalType.CROSS_SIGNAL;
                    UUID groupId = sig.getGroup(entering);
                    String secId = groupId != null ? groupId.toString() : sig.id.toString();
                    aheadSignals.add(new AheadSignal(secId, sig.id, primary, distance, Double.NaN, blocked, linked));
                    if (blocked) {
                        hitBlocked[0] = true;
                    }
                }
            }
            return stationTarget[0] != null || hitBlocked[0];
        };

        if (wpPreview != null && forward == (wpPreview.direction() > 0)) {
            wpPreview.traverse(MAX_LOOKAHEAD_METERS, listener);
        } else if (destination != null && forward == !shadow.navigation.destinationBehindTrain) {
            TravellingPoint scout = CreateWaypointSupport.copyPoint(startPoint);
            double range = Math.min(MAX_LOOKAHEAD_METERS, Math.max(0.0, shadow.navigation.distanceToDestination) + 50.0);
            TrackGraph scoutGraph = RailxCompat.connected(shadow.graph);
            scout.travel(
                    scoutGraph,
                    range * (forward ? 1.0 : -1.0),
                    shadow.navigation.controlSignalScout(),
                    listener,
                    scout.ignoreTurns());
        } else {
            return null;
        }

        // Fallback if destination is within final few meters and scout started past its exact point.
        if (stationTarget[0] == null && stopMatch != null && !waypoint
                && Double.isFinite(shadow.navigation.distanceToDestination)
                && shadow.navigation.distanceToDestination >= -StationStopControl.ARRIVAL_DISTANCE_M
                && shadow.navigation.distanceToDestination <= MAX_LOOKAHEAD_METERS) {
            stationTarget[0] = new DmiState.Target(
                    DmiState.TargetKind.STATION,
                    stopMatch.name != null ? stopMatch.name : "",
                    Math.max(0.0, shadow.navigation.distanceToDestination),
                    0.0);
        }

        List<CtcsControl.Section> sections = new ArrayList<>(aheadSignals.size());
        for (AheadSignal sig : aheadSignals) {
            sections.add(new CtcsControl.Section(
                    sig.id(),
                    sig.aheadM(),
                    sig.blocked() ? CtcsControl.Occupancy.BLOCKED : CtcsControl.Occupancy.CLEAR,
                    sig.linked()));
        }
        publishWaysideAspects(dim, trainId, aheadSignals, sections);

        StationStopControl.StationObservation stationObs = null;
        if (stopMatch != null && stopMatch.id != null
                && Double.isFinite(shadow.navigation.distanceToDestination)
                && Math.abs(shadow.navigation.distanceToDestination) <= StationStopControl.ARRIVAL_DISTANCE_M) {
            stationObs = new StationStopControl.StationObservation(
                    stopMatch.id.toString(),
                    stopMatch.name != null ? stopMatch.name : "",
                    shadow.navigation.distanceToDestination);
        }

        boolean navigating = destination != null && !shadow.cabConflict;
        boolean departurePermitted = !shadow.psiStalled
                && (!shadow.stationStop.state().waitingForDeparture()
                        || destination != null
                        || schedule == null
                        || shadow.runtime.paused
                        || shadow.runtime.completed);
        String trainNumber = shadow.displayTrainTitle != null ? shadow.displayTrainTitle : "";

        double ctcsLineLimitKmh = TrainControl.LINE_SPEED_LIMIT_KMH;
        if (shadow.effectiveThrottle < 0.999) {
            ctcsLineLimitKmh = CreateShadowTrainManager.cachedSpeedLimitKmh(trainId, shadow, sim);
        }

        int navDir = destination != null ? (shadow.navigation.destinationBehindTrain ? -1 : 1) : 0;
        return new RouteObservation(
                stationTarget[0],
                stationLabel,
                hitBlocked[0] ? "Create / 前方待信号" : "Create",
                trainNumber,
                "",
                "",
                sections,
                List.of(),
                navigating,
                shadow.waypointTransitionActive,
                departurePermitted,
                stationObs,
                true, // Scheduled trains use the same per-carriage CEE boost as manual driving.
                ctcsLineLimitKmh,
                navDir);
    }

    private static void publishWaysideAspects(
            String dim, UUID trainId, List<AheadSignal> signals, List<CtcsControl.Section> sections) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) return;
        ResourceLocation dimLoc = ResourceLocation.tryParse(dim);
        if (dimLoc == null) return;
        ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, dimLoc));
        if (level == null) return;
        if (sections.isEmpty()) {
            CreateSignalAspects.publish(level, trainId, List.of());
            return;
        }
        List<willow.train.hexie.traincontrol.cab.CtcsProfile.Code> codes = CtcsControl.codesAtSignals(sections);
        int count = Math.min(codes.size(), signals.size());
        long sig = 17L * count;
        for (int i = 0; i < count; i++) {
            AheadSignal s = signals.get(i);
            sig = sig * 31L + s.boundaryId().hashCode();
            sig = sig * 31L + (s.primary() ? 1 : 0);
            sig = sig * 31L + codes.get(i).ordinal();
            sig = sig * 31L + Math.round(s.aheadM() * 0.25); // 4m quantization for distant lamp refresh
        }
        Long prevSig = LAST_WAYSIDE_PUBLISH_SIG.get(trainId);
        if (prevSig != null && prevSig.longValue() == sig && (tickCounter & 3) != 0) {
            return;
        }
        LAST_WAYSIDE_PUBLISH_SIG.put(trainId, sig);
        List<CreateSignalAspects.Lamp> lamps = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            AheadSignal s = signals.get(i);
            if (s.id().startsWith("railways:buffer/")) continue;
            lamps.add(new CreateSignalAspects.Lamp(s.boundaryId(), s.primary(), s.aheadM(), codes.get(i)));
        }
        CreateSignalAspects.publish(level, trainId, lamps);
    }

    private record OtherTrainOccupancy(List<Double> routeCoords, Set<Long> occupiedEdgeIds) {}

    private static CachedLookaheadChain resolveOrExtendLookaheadChain(
            String dim,
            TrackNetwork net,
            UUID trainId,
            DirectedEdge lookaheadTail,
            int lookaheadSteer,
            long trackGen,
            long netTopoRev,
            DirectedLookaheadKey laKey,
            double neededWalkM) {
        CachedLookaheadChain cached = MANUAL_LOOKAHEAD_CACHE.get(trainId);
        if (cached != null && cached.key().equals(laKey) && cached.totalLengthM() >= neededWalkM - 1.0) {
            return cached;
        }
        List<CachedLookaheadEdge> built = new ArrayList<>(64);
        List<CachedLookaheadEdge> pointEdges = new ArrayList<>(16);
        Set<DirectedEdge> walked = new HashSet<>(64);
        DirectedEdge cursor = lookaheadTail;
        walked.add(cursor);
        double walkedDist = 0.0;

        // Incremental rolling shift: if the train advanced along the previously cached chain with matching
        // steer & track revisions, reuse the unconsumed suffix and only walk the new tail edges!
        if (cached != null
                && cached.key().lookaheadSteer() == lookaheadSteer
                && cached.key().trackGen() == trackGen
                && cached.key().netTopoRev() == netTopoRev) {
            List<CachedLookaheadEdge> oldEdges = cached.edges();
            int matchIdx = -1;
            int searchLimit = Math.min(oldEdges.size(), 16);
            for (int i = 0; i < searchLimit; i++) {
                if (oldEdges.get(i).edge().equals(lookaheadTail)) {
                    matchIdx = i;
                    break;
                }
            }
            if (matchIdx >= 0) {
                for (int i = matchIdx + 1, n = oldEdges.size(); i < n; i++) {
                    CachedLookaheadEdge old = oldEdges.get(i);
                    if (!walked.add(old.edge())) break;
                    CachedLookaheadEdge shifted = new CachedLookaheadEdge(
                            old.edge(), old.lengthM(), walkedDist, old.hasPoints());
                    built.add(shifted);
                    if (shifted.hasPoints()) pointEdges.add(shifted);
                    walkedDist += old.lengthM();
                    cursor = old.edge();
                }
            }
        }

        while (walkedDist < neededWalkM) {
            Optional<DirectedEdge> nextOpt = net.nextContinuation(cursor, lookaheadSteer);
            if (nextOpt.isEmpty()) break;
            DirectedEdge de = nextOpt.get();
            if (!CreateTrackGraphBridge.isCreateEdge(de.edgeId()) || !walked.add(de)) break;
            double edgeLen = net.arcLength(de.edgeId()).length();
            boolean hasPts = false;
            Optional<CreateEdgeRef> refOpt = CreateTrackGraphBridge.lookupEdge(dim, de.edgeId());
            if (refOpt.isPresent()) {
                var ed = refOpt.get().edge().getEdgeData();
                hasPts = ed != null && !ed.getPoints().isEmpty();
            }
            CachedLookaheadEdge entry = new CachedLookaheadEdge(de, edgeLen, walkedDist, hasPts);
            built.add(entry);
            if (hasPts) pointEdges.add(entry);
            walkedDist += edgeLen;
            cursor = de;
        }
        CachedLookaheadChain next = new CachedLookaheadChain(laKey, built, pointEdges, walkedDist);
        MANUAL_LOOKAHEAD_CACHE.put(trainId, next);
        return next;
    }

    private static OtherTrainOccupancy collectOtherTrainOccupancy(
            TrainSimulationWorld sim,
            TrainSimulationWorld.ConsistState self,
            TrackRoute route,
            List<DirectedEdge> routeEdges) {
        Map<Long, List<Double>> occByEdge = null;
        for (TrainSimulationWorld.ConsistState other : sim.allRuntimeStates()) {
            if (other.trainId().equals(self.trainId())) continue;
            if (!other.dimensionId().equals(self.dimensionId()) || other.routeBinding() == null) continue;
            if (occByEdge == null) occByEdge = new java.util.HashMap<>();
            RouteBinding otherBinding = other.routeBinding();
            for (var bp : other.runtime().placement().bogeyPositions().values()) {
                var ep = otherBinding.locateEdge(bp.distance());
                occByEdge.computeIfAbsent(ep.edgeId(), k -> new ArrayList<>(4)).add(ep.edgeArcLengthM());
            }
        }
        if (occByEdge == null || occByEdge.isEmpty()) {
            return new OtherTrainOccupancy(List.of(), Set.of());
        }
        List<Double> routeCoords = null;
        double edgeStartM = 0.0;
        for (int i = 0; i < routeEdges.size(); i++) {
            DirectedEdge de = routeEdges.get(i);
            double edgeLen = route.segmentLength(i);
            List<Double> edgeOffsets = occByEdge.get(de.edgeId());
            if (edgeOffsets != null) {
                if (routeCoords == null) routeCoords = new ArrayList<>(edgeOffsets.size() * 2);
                for (double sM : edgeOffsets) {
                    double clamped = Math.clamp(sM, 0.0, edgeLen);
                    double onRoute = edgeStartM + (de.direction() == Direction.FORWARD ? clamped : (edgeLen - clamped));
                    routeCoords.add(onRoute);
                }
            }
            edgeStartM += edgeLen;
        }
        return new OtherTrainOccupancy(
                routeCoords == null ? List.of() : routeCoords,
                occByEdge.keySet());
    }

    private static boolean isSignalBlocked(
            GlobalRailwayManager railways,
            SignalBoundary signal,
            TrackNode enteringNode,
            TrackNode leavingNode,
            UUID selfTrainId) {
        if (signal.isForcedRed(enteringNode)) {
            return true;
        }
        UUID enteringGroupId = signal.getGroup(enteringNode);
        UUID leavingGroupId = signal.getGroup(leavingNode);
        if (enteringGroupId == null || enteringGroupId.equals(leavingGroupId)) {
            // Invalid signal loop or unresolved group -> fail-safe STOP.
            return true;
        }
        if (railways == null || railways.signalEdgeGroups == null) {
            return false;
        }
        SignalEdgeGroup group = railways.signalEdgeGroups.get(enteringGroupId);
        if (group == null) {
            return true;
        }
        return CreateShadowTrainManager.isGroupOccupiedByOther(group, selfTrainId)
                && CreateOccupancyBridge.isGroupOccupiedByOther(group, selfTrainId);
    }

    private static boolean isIntervalOccupied(
            List<Double> coords, Direction travel, double start, double end, boolean exclusiveEnd) {
        for (double c : coords) {
            if (travel == Direction.FORWARD) {
                if (c >= start - 1e-6 && (exclusiveEnd ? c < end - 1e-6 : c <= end + 1e-6)) {
                    return true;
                }
            } else {
                if (c <= start + 1e-6 && (exclusiveEnd ? c > end + 1e-6 : c >= end - 1e-6)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static double pointArcLengthOnHexieEdge(
            String dim, long hexieEdgeId, CreateEdgeRef ref, TrackEdgePoint point) {
        TrackNetwork net = NeoForgeHexieServerState.trackNetwork(dim);
        double hexieLen = (net != null && net.hasEdge(hexieEdgeId))
                ? net.arcLength(hexieEdgeId).length()
                : ref.edge().getLength();
        return pointArcLengthOnHexieEdge(ref, hexieLen, point);
    }

    private static double pointArcLengthOnHexieEdge(CreateEdgeRef ref, double hexieEdgeLen, TrackEdgePoint point) {
        double createLen = ref.edge().getLength();
        if (!Double.isFinite(createLen) || createLen <= 1e-9 || !Double.isFinite(hexieEdgeLen) || hexieEdgeLen <= 0.0) {
            return 0.0;
        }
        double createPos = point.getLocationOn(ref.edge());
        double canonicalPos = ref.edgeInverted() ? (createLen - createPos) : createPos;
        double frac = Math.clamp(canonicalPos / createLen, 0.0, 1.0);
        return frac * hexieEdgeLen;
    }

    static boolean isCreateSignal(long signalId) {
        return (signalId & SIGNAL_ID_TAG_MASK) == CREATE_SIGNAL_ANCHOR_TAG;
    }

    private static long packSignalAnchorId(UUID signalUuid, Direction facing) {
        long h = SIGNAL_SEED;
        if (signalUuid != null) {
            h = mix64(h ^ signalUuid.getMostSignificantBits());
            h = mix64(h ^ signalUuid.getLeastSignificantBits());
        }
        h = mix64(h ^ (facing == Direction.FORWARD ? 1L : 2L));
        return CREATE_SIGNAL_ANCHOR_TAG | (h & ~SIGNAL_ID_TAG_MASK);
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58_476D_1CE4_E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D0_49BB_1331_11EBL;
        return z ^ (z >>> 31);
    }
}
