package willow.train.hexie.compat.create.signal;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.GlobalRailwayManager;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.EdgePointType;
import com.simibubi.create.content.trains.graph.TrackEdge;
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
        boolean hasCreateEdge = false;
        for (DirectedEdge de : routeEdges) {
            if (CreateTrackGraphBridge.isCreateEdge(de.edgeId())) {
                hasCreateEdge = true;
                break;
            }
        }
        if (!hasCreateEdge) {
            // Fall through to HeXie's default Z1SignalRouteObserver.
            return null;
        }

        GlobalRailwayManager railways = Create.RAILWAYS;
        TrackRoute route = binding.route();
        String dim = CreateTrackGraphBridge.normalizeDimension(state.dimensionId());
        Direction travel = cabDirection < 0 ? Direction.BACKWARD : Direction.FORWARD;

        double headM = 0.0;
        var bogeyPositions = state.runtime().placement().bogeyPositions();
        if (!bogeyPositions.isEmpty()) {
            double best = cabDirection >= 0 ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
            for (var bp : bogeyPositions.values()) {
                double d = bp.distance();
                if (cabDirection >= 0 ? d > best : d < best) {
                    best = d;
                }
            }
            if (Double.isFinite(best)) {
                headM = best;
            }
        }

        // If this consist has an active passive HexieShadowTrain with a Create schedule or station
        // approach navigation, observe along Create's live Navigation / Waypoint preview so
        // AutomaticTrainControl, DMI, wayside CTCS2 lamps, and Steam 'n' Rails waypoints stay 100% aligned.
        Optional<HexieShadowTrain> shadowOpt = CreateShadowTrainManager.shadowTrain(trainId);
        if (shadowOpt.isPresent()) {
            HexieShadowTrain shadow = shadowOpt.get();
            boolean hasActiveAutoOrApproach = !shadow.cabConflict
                    && !shadow.timetableConflict
                    && !shadow.manualCabMode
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

        // Collect longitudinal route coordinates of other HeXie consists sharing this route, plus
        // whole-edge occupancy IDs for edges walked beyond the 256m bound route window.
        List<Double> otherHexieCoords = collectOtherTrainRouteCoords(sim, state, route, routeEdges);
        Set<Long> otherOccupiedEdgeIds = collectOtherOccupiedEdgeIds(sim, state);

        // Build full 16,000m ahead scan list: bound route edges in travel direction + TrackNetwork lookahead
        // honoring manual steering (matching H:\hexie CreateDmiRouteSource + CreateManualSignalPreview).
        List<DirectedEdge> scanEdges = new ArrayList<>(routeEdges.size() + 32);
        List<Double> scanEdgeLens = new ArrayList<>(routeEdges.size() + 32);
        List<Double> scanEdgeBaseAheadM = new ArrayList<>(routeEdges.size() + 32);
        List<Boolean> scanEdgeInBoundRoute = new ArrayList<>(routeEdges.size() + 32);
        List<Double> scanEdgeRouteStartM = new ArrayList<>(routeEdges.size() + 32);
        Set<Long> visitedEdgeIds = new HashSet<>(routeEdges.size() * 2 + 32);

        double boundAheadDistM = 0.0;
        if (travel == Direction.FORWARD) {
            double edgeStartM = 0.0;
            for (int i = 0; i < routeEdges.size(); i++) {
                DirectedEdge de = routeEdges.get(i);
                double edgeLen = route.segmentLength(i);
                double edgeEndM = edgeStartM + edgeLen;
                visitedEdgeIds.add(de.edgeId());
                if (edgeEndM >= headM - 1e-4) {
                    scanEdges.add(de);
                    scanEdgeLens.add(edgeLen);
                    scanEdgeBaseAheadM.add(edgeStartM - headM);
                    scanEdgeInBoundRoute.add(true);
                    scanEdgeRouteStartM.add(edgeStartM);
                }
                edgeStartM = edgeEndM;
            }
            boundAheadDistM = Math.max(0.0, route.maximumDistance() - headM);
        } else {
            double edgeStartM = route.maximumDistance();
            for (int i = routeEdges.size() - 1; i >= 0; i--) {
                DirectedEdge de = routeEdges.get(i);
                double edgeLen = route.segmentLength(i);
                double segStartM = edgeStartM - edgeLen;
                visitedEdgeIds.add(de.edgeId());
                if (segStartM <= headM + 1e-4) {
                    scanEdges.add(de.reverse());
                    scanEdgeLens.add(edgeLen);
                    scanEdgeBaseAheadM.add(headM - edgeStartM);
                    scanEdgeInBoundRoute.add(true);
                    scanEdgeRouteStartM.add(segStartM);
                }
                edgeStartM = segStartM;
            }
            boundAheadDistM = Math.max(0.0, headM - route.minimumDistance());
        }

        TrackNetwork net = binding.network();
        int lookaheadSteer = travel == Direction.FORWARD ? state.manualSteer() : -state.manualSteer();
        DirectedEdge lookaheadTail = scanEdges.isEmpty() ? null : scanEdges.get(scanEdges.size() - 1);

        List<AheadSignal> aheadSignals = new ArrayList<>();
        GlobalStation proximityStation = null;
        double proximitySignedDistM = Double.POSITIVE_INFINITY;
        boolean hitBlocked = false;

        // 1. Scan bound route edges first; terminate immediately upon hitting a blocked signal.
        for (int i = 0; i < scanEdges.size() && !hitBlocked; i++) {
            DirectedEdge de = scanEdges.get(i);
            double edgeLen = scanEdgeLens.get(i);
            double baseAheadM = scanEdgeBaseAheadM.get(i);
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

                if (pt instanceof SignalBoundary signal && signal.canNavigateVia(enteringNode)) {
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

        // 2. Lazy edge-by-edge lookahead beyond the bound route window (matching H:\hexie CreateManualSignalPreview):
        //    stops immediately upon hitting the first blocked signal or dead-end instead of walking 16,000m up-front!
        if (!hitBlocked && net != null && lookaheadTail != null && boundAheadDistM < MAX_LOOKAHEAD_METERS) {
            DirectedEdge cursor = lookaheadTail;
            double cursorAhead = boundAheadDistM;
            Set<DirectedEdge> walked = new HashSet<>();
            walked.add(cursor);
            while (!hitBlocked && cursorAhead < MAX_LOOKAHEAD_METERS) {
                Optional<DirectedEdge> nextOpt = net.nextContinuation(cursor, lookaheadSteer);
                if (nextOpt.isEmpty()) break;
                DirectedEdge de = nextOpt.get();
                if (visitedEdgeIds.contains(de.edgeId()) || !walked.add(de)) break;
                double edgeLen = net.arcLength(de.edgeId()).length();
                double baseAheadM = cursorAhead;
                cursorAhead += edgeLen;
                cursor = de;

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
                        : (travel == Direction.FORWARD ? route.maximumDistance() : route.minimumDistance());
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
                ctcsLineLimitKmh = sim.resolvePowerFractionSpeedLimitKmh(
                        trainId, shadow.effectiveThrottle, TrainControl.LINE_SPEED_LIMIT_KMH);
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
                shadowOpt.map(s -> s.externalTractionPowered).orElse(true),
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
        CreateWaypointSupport.Preview wpPreview = waypoint ? CreateWaypointSupport.preview(shadow) : null;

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
            scout.travel(
                    shadow.graph,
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
            // Translate Create schedule throttle percentage (power cap) into a CTCS speed limit
            // through the train's active API-5 DynamicsSolver so swapping solvers updates this automatically.
            ctcsLineLimitKmh = sim.resolvePowerFractionSpeedLimitKmh(
                    trainId, shadow.effectiveThrottle, TrainControl.LINE_SPEED_LIMIT_KMH);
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
                shadow.externalTractionPowered,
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
        List<CreateSignalAspects.Lamp> lamps = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            AheadSignal sig = signals.get(i);
            lamps.add(new CreateSignalAspects.Lamp(sig.boundaryId(), sig.primary(), sig.aheadM(), codes.get(i)));
        }
        CreateSignalAspects.publish(level, trainId, lamps);
    }

    private static Set<Long> collectOtherOccupiedEdgeIds(
            TrainSimulationWorld sim, TrainSimulationWorld.ConsistState self) {
        Set<Long> occupied = null;
        for (TrainSimulationWorld.ConsistState other : sim.allRuntimeStates()) {
            if (other.trainId().equals(self.trainId())) continue;
            if (!other.dimensionId().equals(self.dimensionId()) || other.routeBinding() == null) continue;
            if (occupied == null) occupied = new HashSet<>();
            for (var bp : other.runtime().placement().bogeyPositions().values()) {
                occupied.add(other.routeBinding().locateEdge(bp.distance()).edgeId());
            }
        }
        return occupied == null ? Set.of() : occupied;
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

    private static List<Double> collectOtherTrainRouteCoords(
            TrainSimulationWorld sim,
            TrainSimulationWorld.ConsistState self,
            TrackRoute route,
            List<DirectedEdge> routeEdges) {
        Map<Long, List<Double>> occByEdge = null;
        for (TrainSimulationWorld.ConsistState other : sim.allRuntimeStates()) {
            if (other.trainId().equals(self.trainId())) {
                continue;
            }
            if (!other.dimensionId().equals(self.dimensionId()) || other.routeBinding() == null) {
                continue;
            }
            if (occByEdge == null) {
                occByEdge = new LinkedHashMap<>();
            }
            for (var bp : other.runtime().placement().bogeyPositions().values()) {
                var ep = other.routeBinding().locateEdge(bp.distance());
                occByEdge.computeIfAbsent(ep.edgeId(), k -> new ArrayList<>()).add(ep.edgeArcLengthM());
            }
        }
        if (occByEdge == null || occByEdge.isEmpty()) {
            return List.of();
        }
        List<Double> routeCoords = new ArrayList<>();
        double edgeStartM = 0.0;
        for (int i = 0; i < routeEdges.size(); i++) {
            DirectedEdge de = routeEdges.get(i);
            double edgeLen = route.segmentLength(i);
            List<Double> edgeOffsets = occByEdge.get(de.edgeId());
            if (edgeOffsets != null) {
                for (double sM : edgeOffsets) {
                    double clamped = Math.clamp(sM, 0.0, edgeLen);
                    double onRoute = edgeStartM + (de.direction() == Direction.FORWARD ? clamped : (edgeLen - clamped));
                    routeCoords.add(onRoute);
                }
            }
            edgeStartM += edgeLen;
        }
        return routeCoords;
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

    private static String formatWorldClock() {
        ServerLevel overworld = NeoForgeHexieServerState.levelByDimension("minecraft:overworld");
        if (overworld == null) {
            return "";
        }
        long dayTime = (overworld.getDayTime() + 6000L) % 24000L;
        int hours = (int) (dayTime / 1000L);
        int minutes = (int) ((dayTime % 1000L) * 60L / 1000L);
        return String.format("%02d:%02d", hours, minutes);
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
