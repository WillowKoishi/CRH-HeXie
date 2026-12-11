package willow.train.hexie.compat.mtr.signal;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.mtr.core.data.Platform;
import org.mtr.core.data.Route;
import org.mtr.core.data.Station;
import org.mtr.core.operation.ArrivalResponse;
import org.mtr.core.operation.ArrivalsResponse;
import org.mtr.core.simulation.Simulator;
import org.mtr.libraries.it.unimi.dsi.fastutil.longs.LongAVLTreeSet;
import org.mtr.libraries.it.unimi.dsi.fastutil.longs.LongArrayList;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import willow.train.hexie.compat.mtr.signal.MtrOccupancyBridge.HeXieMtrTrainState;
import willow.train.hexie.compat.mtr.track.MtrSimulatorAccess;
import willow.train.hexie.compat.mtr.track.MtrTrackGraphBridge;
import willow.train.hexie.compat.mtr.track.MtrTrackGraphBridge.MtrEdgeRef;
import willow.train.hexie.compat.mtr.track.MtrTrackGraphBridge.PlatformSnapshot;
import willow.train.hexie.compat.mtr.track.MtrTrackGraphBridge.RailSnapshot;
import willow.train.hexie.compat.mtr.track.MtrTrackGraphBridge.RouteSnapshot;
import willow.train.hexie.compat.mtr.track.MtrTrackGraphBridge.RouteStopSnapshot;
import willow.train.hexie.compat.mtr.track.MtrTrackGraphBridge.SimulatorSnapshot;
import willow.train.hexie.mc.neoforge1211.traincontrol.NeoForgeCabBridge;
import willow.train.hexie.mc.neoforge1211.traincontrol.NeoForgeCabBridge.ExternalPassengerDisplaySource;
import willow.train.hexie.mc.neoforge1211.traincontrol.NeoForgeCabBridge.PassengerDisplayEndpoints;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.running.dynamics.RouteBinding;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.track.engine.Direction;
import willow.train.hexie.track.engine.SignalAnchor;
import willow.train.hexie.track.graph.TrackRoute;
import willow.train.hexie.track.spi.SignalAnchorFeed;
import willow.train.hexie.track.spi.StationDirectoryFeed;
import willow.train.hexie.track.spi.StationDirectoryFeed.DoorSide;
import willow.train.hexie.track.spi.StationDirectoryFeed.LineMetadata;
import willow.train.hexie.track.spi.StationDirectoryFeed.StationAnchor;
import willow.train.hexie.traincontrol.cab.CtcsProfile;
import willow.train.hexie.traincontrol.cab.DmiState;
import willow.train.hexie.traincontrol.cab.StationStopControl;
import willow.train.hexie.traincontrol.ctcs2.CtcsControl;
import willow.train.hexie.traincontrol.spi.ExternalDispatchFeed;

/**
 * Synchronizes MTR 4.1 {@link Station}/{@link Platform}/{@link Route} metadata into HeXie's
 * {@link StationDirectoryFeed}, registers MTR color-block signal anchors into {@link SignalAnchorFeed},
 * provides live CTCS-2 {@link ExternalDispatchFeed} + interior PIS {@link ExternalPassengerDisplaySource}
 * observations for HeXie consists running on MTR rails, and injects live HeXie train arrivals into
 * MTR PIDS / web-map {@link ArrivalsResponse}s.
 */
public final class MtrSignalDispatchBridge implements ExternalDispatchFeed, ExternalPassengerDisplaySource {
    private static final double MAX_LOOKAHEAD_M = 1600.0;
    private static final double MIN_ETA_SPEED_MPS = 8.0;
    private static final long SIGNAL_SEED = 0x9E37_79B9_7F4A_7C15L ^ 0x4D54_5234_5349_474EL;

    private static final MtrSignalDispatchBridge INSTANCE = new MtrSignalDispatchBridge();
    private static final AtomicBoolean REGISTERED = new AtomicBoolean(false);

    private static final Map<String, Long> LAST_SYNCED_SEQ_BY_DIM = new ConcurrentHashMap<>();
    private static final Map<String, Map<Long, SignalAnchor>> SYNCED_SIGNALS_BY_DIM = new ConcurrentHashMap<>();
    private static final Map<String, Map<String, StationAnchor>> SYNCED_STATIONS_BY_DIM = new ConcurrentHashMap<>();
    private static final Map<String, Map<String, LineMetadata>> SYNCED_LINES_BY_DIM = new ConcurrentHashMap<>();
    private static final Map<String, Map<String, PlatformSnapshot>> RAIL_HEX_TO_PLATFORM_BY_DIM = new ConcurrentHashMap<>();

    private MtrSignalDispatchBridge() {}

    /** Registers MTR station/route/signal directory sync and CTCS-2/PIS dispatch feeds (idempotent). */
    public static void register() {
        if (!REGISTERED.compareAndSet(false, true)) {
            return;
        }
        NeoForgeCabBridge.addExternalDispatchFeed(INSTANCE);
        NeoForgeCabBridge.addExternalPassengerDisplaySource(INSTANCE);
        NeoForge.EVENT_BUS.addListener(MtrSignalDispatchBridge::onServerTickPost);
        NeoForge.EVENT_BUS.addListener(MtrSignalDispatchBridge::onServerStopping);
    }

    private static void onServerTickPost(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (server == null) return;
        for (ServerLevel level : server.getAllLevels()) {
            String dim = level.dimension().location().toString();
            Optional<SimulatorSnapshot> snapOpt = MtrTrackGraphBridge.latestSnapshot(dim);
            if (snapOpt.isEmpty()) continue;
            SimulatorSnapshot snap = snapOpt.get();
            Long prevSeq = LAST_SYNCED_SEQ_BY_DIM.get(dim);
            if (prevSeq != null && prevSeq == snap.sequence()) {
                continue;
            }
            syncDimensionDirectoryAndSignals(dim, snap);
            LAST_SYNCED_SEQ_BY_DIM.put(dim, snap.sequence());
        }
    }

    private static void onServerStopping(ServerStoppingEvent event) {
        LAST_SYNCED_SEQ_BY_DIM.clear();
        SYNCED_SIGNALS_BY_DIM.clear();
        SYNCED_STATIONS_BY_DIM.clear();
        SYNCED_LINES_BY_DIM.clear();
        RAIL_HEX_TO_PLATFORM_BY_DIM.clear();
    }

    private static void syncDimensionDirectoryAndSignals(String dim, SimulatorSnapshot snap) {
        Map<String, PlatformSnapshot> railToPlatform = new HashMap<>();
        Map<String, StationAnchor> desiredStations = new LinkedHashMap<>();
        Map<String, LineMetadata> desiredLines = new LinkedHashMap<>();
        Map<Long, SignalAnchor> desiredSignals = new LinkedHashMap<>();

        // 1. Platforms -> StationAnchors
        for (PlatformSnapshot pf : snap.platformsById().values()) {
            if (pf.railHexId().isEmpty()) continue;
            railToPlatform.put(pf.railHexId(), pf);
            Optional<Long> edgeIdOpt = MtrTrackGraphBridge.lookupHexieEdgeId(dim, pf.railHexId());
            if (edgeIdOpt.isEmpty()) continue;
            long edgeId = edgeIdOpt.get();
            Optional<MtrEdgeRef> refOpt = MtrTrackGraphBridge.lookupEdge(dim, edgeId);
            if (refOpt.isEmpty()) continue;
            MtrEdgeRef ref = refOpt.get();

            Set<String> lineIds = new LinkedHashSet<>();
            for (Long routeId : pf.routeIds()) {
                lineIds.add("mtr:route:" + routeId);
            }
            Direction facing = (ref.speedLimitFwdMps() <= 0.0 && ref.speedLimitBwdMps() > 0.0)
                    ? Direction.BACKWARD
                    : Direction.FORWARD;
            String stationKey = "mtr:platform:" + pf.platformId();
            String displayName = formatStationDisplayName(pf.stationName(), pf.platformName());
            double len = Math.max(0.0, ref.lengthM());
            desiredStations.put(
                    stationKey,
                    new StationAnchor(
                            stationKey,
                            displayName,
                            pf.platformName(),
                            lineIds,
                            edgeId,
                            0.0,
                            len,
                            len * 0.5,
                            facing,
                            DoorSide.BOTH));
        }
        RAIL_HEX_TO_PLATFORM_BY_DIM.put(dim, Map.copyOf(railToPlatform));

        // 2. Routes -> LineMetadata
        for (RouteSnapshot route : snap.routesById().values()) {
            if (route.hidden()) continue;
            List<String> orderedStations = new ArrayList<>(route.stops().size());
            for (RouteStopSnapshot stop : route.stops()) {
                orderedStations.add("mtr:platform:" + stop.platformId());
            }
            String lineId = "mtr:route:" + route.routeId();
            String displayName = formatRouteDisplayName(route);
            int argb = 0xFF000000 | (route.colorRgb() & 0x00FFFFFF);
            desiredLines.put(
                    lineId,
                    new LineMetadata(lineId, displayName, argb, orderedStations, route.circular()));
        }

        // 3. Signaled rails -> deterministic 0x78 SignalAnchors
        for (RailSnapshot rs : snap.railsByHexId().values()) {
            if (rs.signalColors().length == 0) continue;
            Optional<Long> edgeIdOpt = MtrTrackGraphBridge.lookupHexieEdgeId(dim, rs.railHexId());
            if (edgeIdOpt.isEmpty()) continue;
            long edgeId = edgeIdOpt.get();
            Optional<MtrEdgeRef> refOpt = MtrTrackGraphBridge.lookupEdge(dim, edgeId);
            if (refOpt.isEmpty()) continue;
            MtrEdgeRef ref = refOpt.get();
            if (ref.speedLimitFwdMps() > 0.0 || ref.speedLimitBwdMps() <= 0.0) {
                long sigId = packSignalId(dim, rs.railHexId(), Direction.FORWARD);
                desiredSignals.put(sigId, new SignalAnchor(
                        sigId, MtrOccupancyBridge.MTR_SIGNAL_SYSTEM_ID, edgeId, 0.0, Direction.FORWARD));
                MtrOccupancyBridge.registerSignalMapping(dim, sigId, rs.railHexId(), !ref.reversed());
            }
            if (ref.speedLimitBwdMps() > 0.0 || ref.speedLimitFwdMps() <= 0.0) {
                long sigId = packSignalId(dim, rs.railHexId(), Direction.BACKWARD);
                desiredSignals.put(sigId, new SignalAnchor(
                        sigId, MtrOccupancyBridge.MTR_SIGNAL_SYSTEM_ID, edgeId, Math.max(0.0, ref.lengthM()), Direction.BACKWARD));
                MtrOccupancyBridge.registerSignalMapping(dim, sigId, rs.railHexId(), ref.reversed());
            }
        }

        reconcileStations(dim, desiredStations);
        reconcileLines(dim, desiredLines);
        reconcileSignals(dim, desiredSignals);
    }

    private static void reconcileStations(String dim, Map<String, StationAnchor> desired) {
        StationDirectoryFeed feed = NeoForgeHexieServerState.stationDirectoryFeed(dim);
        if (feed == null) return;
        Map<String, StationAnchor> synced = SYNCED_STATIONS_BY_DIM.computeIfAbsent(dim, k -> new ConcurrentHashMap<>());
        List<String> removed = new ArrayList<>();
        for (String id : synced.keySet()) {
            if (!desired.containsKey(id)) removed.add(id);
        }
        if (!removed.isEmpty()) {
            removed.forEach(synced::remove);
            feed.removeStations(removed);
        }
        List<StationAnchor> updated = new ArrayList<>();
        for (var e : desired.entrySet()) {
            if (!e.getValue().equals(synced.get(e.getKey()))) {
                synced.put(e.getKey(), e.getValue());
                updated.add(e.getValue());
            }
        }
        if (!updated.isEmpty()) {
            feed.updateStations(updated);
        }
    }

    private static void reconcileLines(String dim, Map<String, LineMetadata> desired) {
        StationDirectoryFeed feed = NeoForgeHexieServerState.stationDirectoryFeed(dim);
        if (feed == null) return;
        Map<String, LineMetadata> synced = SYNCED_LINES_BY_DIM.computeIfAbsent(dim, k -> new ConcurrentHashMap<>());
        List<String> removed = new ArrayList<>();
        for (String id : synced.keySet()) {
            if (!desired.containsKey(id)) removed.add(id);
        }
        if (!removed.isEmpty()) {
            removed.forEach(synced::remove);
            feed.removeLines(removed);
        }
        List<LineMetadata> updated = new ArrayList<>();
        for (var e : desired.entrySet()) {
            if (!e.getValue().equals(synced.get(e.getKey()))) {
                synced.put(e.getKey(), e.getValue());
                updated.add(e.getValue());
            }
        }
        if (!updated.isEmpty()) {
            feed.updateLines(updated);
        }
    }

    private static void reconcileSignals(String dim, Map<Long, SignalAnchor> desired) {
        SignalAnchorFeed feed = NeoForgeHexieServerState.signalAnchorFeed(dim);
        if (feed == null) return;
        Map<Long, SignalAnchor> synced = SYNCED_SIGNALS_BY_DIM.computeIfAbsent(dim, k -> new ConcurrentHashMap<>());
        List<Long> removed = new ArrayList<>();
        for (Long id : synced.keySet()) {
            if (!desired.containsKey(id)) removed.add(id);
        }
        if (!removed.isEmpty()) {
            for (Long id : removed) {
                synced.remove(id);
                MtrOccupancyBridge.unregisterSignalMapping(dim, id);
            }
            feed.removeSignalAnchors(removed);
        }
        List<SignalAnchor> updated = new ArrayList<>();
        for (var e : desired.entrySet()) {
            if (!e.getValue().equals(synced.get(e.getKey()))) {
                synced.put(e.getKey(), e.getValue());
                updated.add(e.getValue());
            }
        }
        if (!updated.isEmpty()) {
            feed.updateSignalAnchors(updated);
        }
    }

    @Override
    public RouteObservation observe(UUID trainId, int cabDirection) {
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null || trainId == null) return null;
        Optional<TrainSimulationWorld.ConsistState> stateOpt = sim.runtimeState(trainId);
        if (stateOpt.isEmpty()) return null;
        TrainSimulationWorld.ConsistState state = stateOpt.get();
        RouteBinding binding = state.routeBinding();
        if (binding == null || binding.edges().isEmpty()) return null;

        List<DirectedEdge> edges = binding.edges();
        boolean hasMtrEdge = false;
        for (DirectedEdge de : edges) {
            if (MtrTrackGraphBridge.isMtrEdge(de.edgeId())) {
                hasMtrEdge = true;
                break;
            }
        }
        if (!hasMtrEdge) {
            return null;
        }

        String dim = MtrSimulatorAccess.normalizeMcDimension(state.dimensionId());
        Optional<SimulatorSnapshot> snapOpt = MtrTrackGraphBridge.latestSnapshot(dim);
        if (snapOpt.isEmpty()) {
            return null;
        }
        SimulatorSnapshot snap = snapOpt.get();
        TrackRoute route = binding.route();
        long selfMtrVid = MtrOccupancyBridge.mtrVehicleId(trainId);
        boolean forward = cabDirection >= 0;

        double headM = 0.0;
        var bogeyPositions = state.runtime().placement().bogeyPositions();
        if (!bogeyPositions.isEmpty()) {
            double best = forward ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
            for (var bp : bogeyPositions.values()) {
                double d = bp.distance();
                if (forward ? d > best : d < best) best = d;
            }
            if (Double.isFinite(best)) headM = best;
        }

        List<CtcsControl.Section> sections = new ArrayList<>();
        List<CtcsProfile.SpeedTarget> speedRestrictions = new ArrayList<>();
        double currentLineLimitKmh = -1.0;
        DmiState.Target nextStationTarget = null;
        String stationLabel = "";
        StationStopControl.StationObservation stationObs = null;
        double bestProxAbs = Double.POSITIVE_INFINITY;
        String lastSeenColorBlockKey = "";
        String currentPlatformRailHex = null;

        Map<String, PlatformSnapshot> railToPf = RAIL_HEX_TO_PLATFORM_BY_DIM.getOrDefault(dim, Map.of());

        // Compute segment intervals along route so we can traverse in either forward or backward cab direction.
        int n = edges.size();
        double[] segStarts = new double[n];
        double[] segEnds = new double[n];
        double cursor = route.minimumDistance();
        for (int i = 0; i < n; i++) {
            segStarts[i] = cursor;
            cursor += route.segmentLength(i);
            segEnds[i] = cursor;
        }

        int startIdx = forward ? 0 : (n - 1);
        int endIdx = forward ? n : -1;
        int step = forward ? 1 : -1;

        for (int i = startIdx; i != endIdx; i += step) {
            DirectedEdge de = edges.get(i);
            double segStart = segStarts[i];
            double segEnd = segEnds[i];
            double entryDistM;
            double midDistM;
            boolean containsHead = headM >= segStart - 0.5 && headM <= segEnd + 0.5;
            if (forward) {
                if (segEnd < headM - StationStopControl.ARRIVAL_DISTANCE_M) continue;
                entryDistM = Math.max(0.0, segStart - headM);
                midDistM = 0.5 * (segStart + segEnd) - headM;
            } else {
                if (segStart > headM + StationStopControl.ARRIVAL_DISTANCE_M) continue;
                entryDistM = Math.max(0.0, headM - segEnd);
                midDistM = headM - 0.5 * (segStart + segEnd);
            }
            if (entryDistM > MAX_LOOKAHEAD_M) break;
            if (!MtrTrackGraphBridge.isMtrEdge(de.edgeId())) continue;

            Optional<MtrEdgeRef> refOpt = MtrTrackGraphBridge.lookupEdge(dim, de.edgeId());
            if (refOpt.isEmpty()) continue;
            MtrEdgeRef ref = refOpt.get();
            RailSnapshot rs = snap.railsByHexId().get(ref.railHexId());
            if (rs == null) continue;

            // Speed limit in actual direction of travel.
            boolean travelAlongCanonicalFwd = (de.direction() == Direction.FORWARD) == forward;
            double edgeLimitMps = ref.speedLimitMps(travelAlongCanonicalFwd);
            if (!Double.isFinite(edgeLimitMps) || edgeLimitMps <= 0.0) {
                edgeLimitMps = Math.max(ref.speedLimitFwdMps(), ref.speedLimitBwdMps());
            }
            if (Double.isFinite(edgeLimitMps) && edgeLimitMps > 0.0) {
                double edgeLimitKmh = edgeLimitMps * 3.6;
                if (containsHead && currentLineLimitKmh < 0.0) {
                    currentLineLimitKmh = edgeLimitKmh;
                } else if (entryDistM > 0.0 && (currentLineLimitKmh < 0.0 || edgeLimitKmh < currentLineLimitKmh - 1.0)) {
                    speedRestrictions.add(new CtcsProfile.SpeedTarget(entryDistM, edgeLimitKmh));
                }
            }

            // Color signal block observation (excluding self mtrVehicleId).
            if (rs.signalColors().length > 0 && entryDistM > 0.0) {
                String blockKey = colorBlockKey(rs.signalColors());
                if (!blockKey.equals(lastSeenColorBlockKey)) {
                    lastSeenColorBlockKey = blockKey;
                    boolean blocked = MtrOccupancyBridge.isRailBlockedByOther(rs, selfMtrVid);
                    sections.add(new CtcsControl.Section(
                            "mtr:" + blockKey,
                            entryDistM,
                            blocked ? CtcsControl.Occupancy.BLOCKED : CtcsControl.Occupancy.CLEAR,
                            false));
                    if (blocked) {
                        break;
                    }
                }
            }

            // Station / Platform observation.
            PlatformSnapshot pf = railToPf.get(ref.railHexId());
            if (pf != null) {
                if (containsHead) {
                    currentPlatformRailHex = ref.railHexId();
                }
                String displayName = formatStationDisplayName(pf.stationName(), pf.platformName());
                if (Math.abs(midDistM) <= StationStopControl.ARRIVAL_DISTANCE_M && Math.abs(midDistM) < bestProxAbs) {
                    bestProxAbs = Math.abs(midDistM);
                    stationObs = new StationStopControl.StationObservation(
                            "mtr:platform:" + pf.platformId(), displayName, midDistM);
                    stationLabel = displayName;
                }
                if (nextStationTarget == null && midDistM > 1.0) {
                    nextStationTarget = new DmiState.Target(DmiState.TargetKind.STATION, displayName, midDistM, 0.0);
                    if (stationLabel.isEmpty()) {
                        stationLabel = displayName;
                    }
                }
            }
        }

        // Resolve matching MTR Route train number / label for DMI.
        String trainNumber = "";
        Optional<PassengerDisplayEndpoints> pisOpt = resolveRouteEndpoints(dim, snap, currentPlatformRailHex, edges);
        if (pisOpt.isPresent()) {
            trainNumber = pisOpt.get().trainNumber();
            if (stationLabel.isEmpty() && !pisOpt.get().destination().isEmpty()) {
                stationLabel = pisOpt.get().destination();
            }
        }

        return new RouteObservation(
                nextStationTarget,
                stationLabel,
                "MTR",
                trainNumber,
                "",
                "",
                sections,
                speedRestrictions,
                nextStationTarget != null,
                false,
                true,
                stationObs,
                true,
                currentLineLimitKmh,
                cabDirection);
    }

    @Override
    public Optional<PassengerDisplayEndpoints> read(UUID trainId) {
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null || trainId == null) return Optional.empty();
        Optional<TrainSimulationWorld.ConsistState> stateOpt = sim.runtimeState(trainId);
        if (stateOpt.isEmpty()) return Optional.empty();
        RouteBinding binding = stateOpt.get().routeBinding();
        if (binding == null || binding.edges().isEmpty()) return Optional.empty();

        String dim = MtrSimulatorAccess.normalizeMcDimension(stateOpt.get().dimensionId());
        Optional<SimulatorSnapshot> snapOpt = MtrTrackGraphBridge.latestSnapshot(dim);
        if (snapOpt.isEmpty()) return Optional.empty();
        return resolveRouteEndpoints(dim, snapOpt.get(), null, binding.edges());
    }

    /**
     * Appends real-time HeXie consist arrivals into MTR 4.1's {@link ArrivalsResponse} (called on the TSC
     * {@link Simulator} thread via {@code MixinArrivalsRequest}) so MTR PIDS screens, Arrival Projectors,
     * and the MTR Web Map display approaching HeXie trains alongside native MTR trains.
     */
    public static void appendHeXieArrivals(
            Simulator simulator,
            LongArrayList platformIds,
            ObjectArrayList<String> platformIdsHex,
            LongArrayList stationIds,
            ObjectArrayList<String> stationIdsHex,
            long maxCountTotal,
            ArrivalsResponse response) {
        if (simulator == null || response == null) return;
        String mcDim = MtrSimulatorAccess.toMcDimensionId(simulator.dimension);
        List<HeXieMtrTrainState> heXieTrains = MtrOccupancyBridge.snapshotTrainStates(mcDim);
        if (heXieTrains.isEmpty()) return;

        // Resolve requested platform IDs the same way ArrivalsRequest.getArrivals does.
        LongAVLTreeSet targetPlatforms = new LongAVLTreeSet();
        if (platformIds != null) targetPlatforms.addAll(platformIds);
        if (platformIdsHex != null) {
            for (String hex : platformIdsHex) {
                long parsed = parseHexSafe(hex);
                if (parsed != 0L) targetPlatforms.add(parsed);
            }
        }
        if (stationIds != null) {
            for (long sid : stationIds) {
                addStationPlatforms(simulator, sid, targetPlatforms);
            }
        }
        if (stationIdsHex != null) {
            for (String hex : stationIdsHex) {
                long sid = parseHexSafe(hex);
                if (sid != 0L) addStationPlatforms(simulator, sid, targetPlatforms);
            }
        }
        if (targetPlatforms.isEmpty()) return;

        long nowMillis = simulator.getCurrentMillis();
        List<ArrivalResponse> additions = new ArrayList<>();
        for (long platformId : targetPlatforms) {
            Platform platform = simulator.platformIdMap.get(platformId);
            if (platform == null || platform.rail == null) continue;
            String pfRailHex = platform.rail.getHexId();
            Route matchingRoute = pickDisplayRoute(platform);
            if (matchingRoute == null) continue;

            for (HeXieMtrTrainState train : heXieTrains) {
                Double distM = train.aheadRailDistanceM().get(pfRailHex);
                if (distM == null) {
                    if (train.occupiedRailHexIds().contains(pfRailHex)) {
                        distM = 0.0;
                    } else {
                        continue;
                    }
                }
                double speed = Math.max(train.speedMps(), MIN_ETA_SPEED_MPS);
                long etaMillis = distM <= 1.0 ? nowMillis : nowMillis + (long) ((distM / speed) * 1000.0);
                long depMillis = etaMillis + Math.max(5000L, platform.getDwellTime());
                String dest = resolveDestinationForPlatform(matchingRoute, platform);
                if (dest.isEmpty() && !train.displayName().isEmpty()) {
                    dest = train.displayName();
                }
                additions.add(new ArrivalResponse(
                        dest,
                        etaMillis,
                        depMillis,
                        0L,
                        true,
                        0L,
                        Math.max(1, train.carriageCount()),
                        matchingRoute,
                        platform));
            }
        }

        if (additions.isEmpty()) return;
        additions.sort(Comparator.comparingLong(ArrivalResponse::getArrival));
        int remaining = maxCountTotal > 0
                ? (int) Math.max(0L, maxCountTotal - response.getArrivals().size())
                : additions.size();
        for (int i = 0; i < Math.min(additions.size(), remaining); i++) {
            response.add(additions.get(i));
        }
    }

    private static void addStationPlatforms(Simulator sim, long stationId, LongAVLTreeSet out) {
        Station st = sim.stationIdMap.get(stationId);
        if (st == null || st.savedRails == null) return;
        for (Platform p : st.savedRails) {
            if (p != null) out.add(p.getId());
        }
    }

    private static Route pickDisplayRoute(Platform platform) {
        if (platform.routes == null || platform.routes.isEmpty()) return null;
        for (Route r : platform.routes) {
            if (r != null && !r.getHidden()) return r;
        }
        return platform.routes.first();
    }

    private static String resolveDestinationForPlatform(Route route, Platform platform) {
        var stops = route.getRoutePlatforms();
        for (int i = 0; i < stops.size(); i++) {
            var rpd = stops.get(i);
            if (rpd != null && rpd.getPlatform() != null && rpd.getPlatform().getId() == platform.getId()) {
                String d = route.getDestination(i);
                if (d != null && !d.isBlank()) return d;
            }
        }
        if (!stops.isEmpty()) {
            var last = stops.get(stops.size() - 1);
            if (last != null && last.getPlatform() != null) {
                return last.getPlatform().getStationName();
            }
        }
        return route.getName() != null ? route.getName() : "";
    }

    private static Optional<PassengerDisplayEndpoints> resolveRouteEndpoints(
            String dim, SimulatorSnapshot snap, String preferredRailHex, List<DirectedEdge> edges) {
        Map<String, PlatformSnapshot> railToPf = RAIL_HEX_TO_PLATFORM_BY_DIM.getOrDefault(dim, Map.of());
        if (railToPf.isEmpty()) return Optional.empty();

        PlatformSnapshot matchedPf = preferredRailHex != null ? railToPf.get(preferredRailHex) : null;
        if (matchedPf == null) {
            for (DirectedEdge de : edges) {
                if (!MtrTrackGraphBridge.isMtrEdge(de.edgeId())) continue;
                Optional<MtrEdgeRef> refOpt = MtrTrackGraphBridge.lookupEdge(dim, de.edgeId());
                if (refOpt.isEmpty()) continue;
                PlatformSnapshot candidate = railToPf.get(refOpt.get().railHexId());
                if (candidate != null && !candidate.routeIds().isEmpty()) {
                    matchedPf = candidate;
                    break;
                }
            }
        }
        if (matchedPf == null || matchedPf.routeIds().isEmpty()) return Optional.empty();

        for (Long routeId : matchedPf.routeIds()) {
            RouteSnapshot route = snap.routesById().get(routeId);
            if (route == null || route.hidden() || route.stops().isEmpty()) continue;
            String trainNo = !route.routeNumber().isBlank() ? route.routeNumber() : cleanMtrName(route.name());
            PlatformSnapshot firstPf = snap.platformsById().get(route.stops().get(0).platformId());
            PlatformSnapshot lastPf = snap.platformsById().get(route.stops().get(route.stops().size() - 1).platformId());
            String origin = firstPf != null ? cleanMtrName(firstPf.stationName()) : "";
            String dest = lastPf != null ? cleanMtrName(lastPf.stationName()) : "";
            return Optional.of(new PassengerDisplayEndpoints(trainNo, origin, dest));
        }
        return Optional.empty();
    }

    private static long packSignalId(String dim, String railHexId, Direction dir) {
        long h = SIGNAL_SEED;
        for (int i = 0; i < dim.length(); i++) h = mix64(h ^ dim.charAt(i));
        for (int i = 0; i < railHexId.length(); i++) h = mix64(h ^ railHexId.charAt(i));
        h = mix64(h ^ (dir == Direction.FORWARD ? 1L : 2L));
        return MtrTrackGraphBridge.MTR_SIGNAL_TAG | (h & ~MtrTrackGraphBridge.TAG_MASK);
    }

    private static String colorBlockKey(int[] colors) {
        if (colors.length == 1) return Integer.toHexString(colors[0]);
        StringBuilder sb = new StringBuilder(colors.length * 9);
        for (int i = 0; i < colors.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(Integer.toHexString(colors[i]));
        }
        return sb.toString();
    }

    /** Formats MTR pipe-delimited multilingual names ({@code "中文|English||extra"}) into clean display text. */
    public static String cleanMtrName(String raw) {
        if (raw == null || raw.isBlank()) return "";
        int doublePipe = raw.indexOf("||");
        String main = doublePipe >= 0 ? raw.substring(0, doublePipe) : raw;
        int pipe = main.indexOf('|');
        if (pipe < 0) return main.trim();
        String first = main.substring(0, pipe).trim();
        String second = main.substring(pipe + 1).replace('|', ' ').trim();
        if (first.isEmpty()) return second;
        if (second.isEmpty()) return first;
        return first + " (" + second + ")";
    }

    private static String formatStationDisplayName(String stationName, String platformName) {
        String st = cleanMtrName(stationName);
        String pf = cleanMtrName(platformName);
        if (st.isEmpty()) return pf.isEmpty() ? "MTR Platform" : ("Platform " + pf);
        if (pf.isEmpty()) return st;
        return st + " [" + pf + "]";
    }

    private static String formatRouteDisplayName(RouteSnapshot route) {
        String name = cleanMtrName(route.name());
        String num = route.routeNumber().trim();
        if (num.isEmpty()) return name;
        if (name.isEmpty()) return num;
        return num + " - " + name;
    }

    private static long parseHexSafe(String hex) {
        if (hex == null || hex.isBlank()) return 0L;
        try {
            return Long.parseUnsignedLong(hex.trim(), 16);
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58_476D_1CE4_E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D0_49BB_1331_11EBL;
        return z ^ (z >>> 31);
    }
}
