package willow.train.hexie.compat.mtr.signal;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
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
import willow.train.hexie.track.engine.Direction;
import willow.train.hexie.track.engine.SignalAnchor;
import willow.train.hexie.track.graph.TrackRoute;
import willow.train.hexie.track.graph.TrackDirectorySync;
import willow.train.hexie.track.graph.TrackNetwork;
import willow.train.hexie.track.spi.SignalAnchorFeed;
import willow.train.hexie.track.spi.StationDirectoryFeed;
import willow.train.hexie.track.spi.StationDirectoryFeed.DoorSide;
import willow.train.hexie.track.spi.StationDirectoryFeed.LineMetadata;
import willow.train.hexie.track.spi.StationDirectoryFeed.StationAnchor;
import willow.train.hexie.traincontrol.cab.CtcsProfile;
import willow.train.hexie.traincontrol.cab.DmiState;
import willow.train.hexie.traincontrol.cab.StationStopControl;
import willow.train.hexie.traincontrol.cab.TrainControl;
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

    private static final Map<String, TrackDirectorySync> DIRECTORIES = new ConcurrentHashMap<>();
    private static final Map<String, MtrServiceIndex> SERVICES = new ConcurrentHashMap<>();

    private MtrSignalDispatchBridge() {}

    /** Registers MTR station/route/signal directory sync and CTCS-2/PIS dispatch feeds (idempotent). */
    public static void register() {
        if (!REGISTERED.compareAndSet(false, true)) {
            return;
        }
        NeoForgeCabBridge.addExternalDispatchFeed(INSTANCE);
        NeoForgeCabBridge.addExternalPassengerDisplaySource(INSTANCE);
        NeoForge.EVENT_BUS.addListener(MtrSignalDispatchBridge::onServerStopping);
    }

    private static void onServerStopping(ServerStoppingEvent event) {
        DIRECTORIES.clear();
        SERVICES.clear();
    }

    public static void syncDimensionDirectoryAndSignals(TrackNetwork network, SimulatorSnapshot previous,
                                                         SimulatorSnapshot snap) {
        TrackDirectorySync directory = DIRECTORIES.computeIfAbsent(snap.mcDimensionId(), k -> new TrackDirectorySync());
        boolean stationsChanged = previous == null || previous.platformsById() != snap.platformsById()
                || platformTracksChanged(previous, snap);
        boolean routesChanged = previous == null || previous.routesById() != snap.routesById();
        if (stationsChanged) syncStations(network, directory, snap);
        if (routesChanged) syncLines(network, directory, snap);
        if (stationsChanged || routesChanged) SERVICES.put(snap.mcDimensionId(), new MtrServiceIndex(snap));
        if (previous == null || previous.signalRails() != snap.signalRails()) syncSignals(network, directory, snap);
    }

    private static boolean platformTracksChanged(SimulatorSnapshot previous, SimulatorSnapshot snap) {
        if (previous.railsByHexId() == snap.railsByHexId()) return false;
        for (var platform : snap.platformsById().values()) {
            String id = platform.railHexId();
            if (previous.railsByHexId().get(id) != snap.railsByHexId().get(id)) return true;
        }
        return false;
    }

    private static void syncStations(TrackNetwork network, TrackDirectorySync directory, SimulatorSnapshot snap) {
        String dim = snap.mcDimensionId();
        Map<String, StationAnchor> desiredStations = new LinkedHashMap<>();
        for (PlatformSnapshot pf : snap.platformsById().values()) {
            if (pf.railHexId().isEmpty()) continue;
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
            double len = network.arcLength(edgeId).length();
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

        directory.stations(network, desiredStations);
    }

    private static void syncLines(TrackNetwork network, TrackDirectorySync directory, SimulatorSnapshot snap) {
        Map<String, LineMetadata> desiredLines = new LinkedHashMap<>();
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

        directory.lines(network, desiredLines);
    }

    private static void syncSignals(TrackNetwork network, TrackDirectorySync directory, SimulatorSnapshot snap) {
        String dim = snap.mcDimensionId();
        Map<Long, SignalAnchor> desiredSignals = new LinkedHashMap<>();
        for (RailSnapshot rs : snap.signalRails().values()) {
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
                        sigId, MtrOccupancyBridge.MTR_SIGNAL_SYSTEM_ID, edgeId, network.arcLength(edgeId).length(), Direction.BACKWARD));
                MtrOccupancyBridge.registerSignalMapping(dim, sigId, rs.railHexId(), ref.reversed());
            }
        }

        directory.signals(network, desiredSignals, id -> MtrOccupancyBridge.unregisterSignalMapping(dim, id));
    }

    @Override
    public RouteObservation observe(UUID trainId, int cabDirection) {
        var state = trainState(trainId);
        if (state == null) return null;
        var view = RouteView.find(state, cabDirection);
        if (view == null) return null;
        return new Lookahead(view, MtrOccupancyBridge.mtrVehicleId(trainId)).observe();
    }

    @Override
    public Optional<PassengerDisplayEndpoints> read(UUID trainId) {
        var state = trainState(trainId);
        if (state == null) return Optional.empty();
        var view = RouteView.find(state, state.lastSpeedMps() < 0 ? -1 : 1);
        return view == null ? Optional.empty() : view.endpoints();
    }

    private static TrainSimulationWorld.ConsistState trainState(UUID id) {
        var sim = NeoForgeHexieServerState.simulationWorld();
        return sim == null || id == null ? null : sim.runtimeState(id).orElse(null);
    }

    /** Both cab and passenger displays use the contiguous MTR track under the leading bogey. */
    private record RouteView(String dimension, SimulatorSnapshot snapshot, RouteBinding binding,
                             RouteBinding.Section section, MtrServiceIndex services,
                             double head, int direction) {
        static RouteView find(TrainSimulationWorld.ConsistState state, int direction) {
            var binding = state.routeBinding();
            if (binding == null || binding.edges().isEmpty()) return null;
            double head = state.headDistanceM(direction);
            var section = binding.sectionAt(head, direction, MtrTrackGraphBridge::isMtrEdge);
            if (section == null) return null;
            String dim = MtrSimulatorAccess.normalizeMcDimension(state.dimensionId());
            var snapshot = MtrTrackGraphBridge.latestSnapshot(dim).orElse(null);
            var services = SERVICES.get(dim);
            if (snapshot == null || services == null) return null;
            return new RouteView(dim, snapshot, binding, section, services, head, direction);
        }

        int step() { return direction < 0 ? -1 : 1; }
        int last() { return direction < 0 ? section.first() : section.last(); }

        MtrEdgeRef edge(int index) {
            return MtrTrackGraphBridge.lookupEdge(dimension, binding.edges().get(index).edgeId()).orElse(null);
        }

        Optional<PassengerDisplayEndpoints> endpoints() {
            if (services.isEmpty()) return Optional.empty();
            int step = step();
            for (int i = section.head(); i != last() + step; i += step) {
                var platform = services.platform(binding.edges().get(i).edgeId());
                if (platform == null) continue;
                var calls = services.calls(platform);
                if (calls.isEmpty()) continue;
                if (calls.size() == 1) return Optional.of(calls.getFirst().display());
                var path = new ArrayList<PlatformSnapshot>();
                int at = 0;
                int first = step > 0 ? section.first() : section.last();
                for (int j = first; j != last() + step; j += step) {
                    if (j == i) at = path.size();
                    var stop = services.platform(binding.edges().get(j).edgeId());
                    if (stop != null) path.add(stop);
                }
                var call = MtrServiceIndex.select(calls, path, at);
                return call == null ? Optional.empty() : Optional.of(call.display());
            }
            return Optional.empty();
        }
    }

    private static final class Lookahead {
        private final RouteView view;
        private final long self;
        private final List<CtcsControl.Section> sections = new ArrayList<>();
        private final List<CtcsProfile.SpeedTarget> restrictions = new ArrayList<>();
        private double lineLimit = -1;
        private BlockEntry block;
        private DmiState.Target next;
        private StationStopControl.StationObservation nearby;

        private record BlockEntry(RailSnapshot rail, int speedCount, DmiState.Target next,
                                  StationStopControl.StationObservation nearby) {}

        Lookahead(RouteView view, long self) {
            this.view = view;
            this.self = self;
        }

        RouteObservation observe() {
            scan();
            var display = view.endpoints().orElse(null);
            String label = nearby != null ? nearby.stationName() : next != null ? next.name() : "";
            if (label.isEmpty() && display != null) label = display.destination();
            return new RouteObservation(next, label, "MTR", display == null ? "" : display.trainNumber(),
                    "", "", sections, restrictions, next != null, false, true, nearby, true,
                    Math.min(lineLimit, TrainControl.LINE_SPEED_LIMIT_KMH), view.direction);
        }

        private void scan() {
            TrackRoute route = view.binding.route();
            int step = view.step();
            // Include the nearest platform behind the head within the stop tolerance.
            int first = view.section.head();
            while (first != (step > 0 ? view.section.first() : view.section.last())) {
                double joint = route.segmentStart(first) + (step > 0 ? 0 : route.segmentLength(first));
                if (step * (view.head - joint) > StationStopControl.ARRIVAL_DISTANCE_M) break;
                first -= step;
            }
            for (int i = first; i != view.last() + step; i += step) {
                double start = route.segmentStart(i);
                double end = start + route.segmentLength(i);
                double entry = Math.max(0, step > 0 ? start - view.head : view.head - end);
                if (entry > MAX_LOOKAHEAD_M) break;
                MtrEdgeRef ref = view.edge(i);
                var rail = ref == null ? null : view.snapshot.railsByHexId().get(ref.railHexId());
                if (rail == null) {
                    block = null;
                    continue;
                }
                boolean canonical = (view.binding.edges().get(i).direction() == Direction.FORWARD) == (step > 0);
                speed(ref, canonical, entry, i == view.section.head());
                if (entry > 0 && blocked(rail, entry)) break;
                var platform = view.services.platform(ref.railHexId());
                if (platform != null) {
                    double mid = 0.5 * (start + end);
                    station(platform, step > 0 ? mid - view.head : view.head - mid);
                }
            }
        }

        private void speed(MtrEdgeRef ref, boolean canonical, double distance, boolean atHead) {
            double mps = ref.speedLimitMps(canonical);
            if (!Double.isFinite(mps) || mps <= 0) mps = ref.speedLimitMps(!canonical);
            if (!Double.isFinite(mps) || mps <= 0) return;
            double kmh = mps * 3.6;
            if (atHead) lineLimit = kmh;
            else if (distance > 0 && (lineLimit < 0 || kmh < lineLimit - 1)) {
                restrictions.add(new CtcsProfile.SpeedTarget(distance, kmh));
            }
        }

        private boolean blocked(RailSnapshot rail, double distance) {
            if (!rail.hasSignals()) {
                block = null;
                return false;
            }
            boolean occupied = MtrOccupancyBridge.isRailBlockedByOther(view.dimension, rail, self);
            if (block != null && rail.sameSignalColors(block.rail)) {
                if (!occupied) return false;
                // One continuous color block has one entry, even when only a later rail is reserved.
                // Keep the limit at the entrance, but never announce a stop inside a closed block.
                while (restrictions.size() > block.speedCount) restrictions.removeLast();
                next = block.next;
                nearby = block.nearby;
                var first = sections.getLast();
                sections.set(sections.size() - 1, new CtcsControl.Section(first.id(), first.distanceM(),
                        CtcsControl.Occupancy.BLOCKED, false));
            } else {
                block = new BlockEntry(rail, restrictions.size(), next, nearby);
                sections.add(new CtcsControl.Section("mtr:" + colorBlockKey(rail), distance,
                        occupied ? CtcsControl.Occupancy.BLOCKED : CtcsControl.Occupancy.CLEAR, false));
            }
            return occupied;
        }

        private void station(PlatformSnapshot platform, double distance) {
            boolean closest = Math.abs(distance) <= StationStopControl.ARRIVAL_DISTANCE_M
                    && (nearby == null || Math.abs(distance) < Math.abs(nearby.distanceM()));
            boolean ahead = next == null && distance > 1;
            if (!closest && !ahead) return;
            String name = formatStationDisplayName(platform.stationName(), platform.platformName());
            if (closest) nearby = new StationStopControl.StationObservation("mtr:platform:" + platform.platformId(), name, distance);
            if (ahead) next = new DmiState.Target(DmiState.TargetKind.STATION, name, distance, 0);
        }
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
        var services = SERVICES.get(mcDim);
        if (heXieTrains.isEmpty() || services == null || services.isEmpty()) return;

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
            var stop = services.platform(pfRailHex);
            if (stop == null || stop.platformId() != platformId) continue;
            var calls = services.calls(stop);
            if (calls.isEmpty()) continue;

            for (HeXieMtrTrainState train : heXieTrains) {
                Double distM = train.aheadRailDistanceM().get(pfRailHex);
                if (distM == null) {
                    if (train.occupiedRailHexIds().contains(pfRailHex)) {
                        distM = 0.0;
                    } else {
                        continue;
                    }
                }
                var call = calls.size() == 1 ? calls.getFirst() : arrivalCall(services, train, stop, calls);
                if (call == null) continue;
                Route matchingRoute = simulator.routeIdMap.get(call.route().routeId());
                if (matchingRoute == null || matchingRoute.getHidden()) continue;
                double speed = Math.max(train.speedMps(), MIN_ETA_SPEED_MPS);
                long etaMillis = distM <= 1.0 ? nowMillis : nowMillis + (long) ((distM / speed) * 1000.0);
                long depMillis = etaMillis + Math.max(5000L, platform.getDwellTime());
                String dest = matchingRoute.getDestination(call.index());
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
        long remaining = maxCountTotal > 0 ? maxCountTotal - response.getArrivals().size() : additions.size();
        for (int i = 0; i < additions.size() && i < remaining; i++) {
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

    private static MtrServiceIndex.Call arrivalCall(MtrServiceIndex services, HeXieMtrTrainState train,
                                                    PlatformSnapshot stop, List<MtrServiceIndex.Call> calls) {
        var path = new ArrayList<PlatformSnapshot>();
        for (String rail : train.aheadRailDistanceM().keySet()) {
            var platform = services.platform(rail);
            if (platform != null) path.add(platform);
        }
        int at = path.indexOf(stop);
        return at < 0 ? null : MtrServiceIndex.select(calls, path, at);
    }

    private static long packSignalId(String dim, String railHexId, Direction dir) {
        long h = SIGNAL_SEED;
        for (int i = 0; i < dim.length(); i++) h = mix64(h ^ dim.charAt(i));
        for (int i = 0; i < railHexId.length(); i++) h = mix64(h ^ railHexId.charAt(i));
        h = mix64(h ^ (dir == Direction.FORWARD ? 1L : 2L));
        return MtrTrackGraphBridge.MTR_SIGNAL_TAG | (h & ~MtrTrackGraphBridge.TAG_MASK);
    }

    private static String colorBlockKey(RailSnapshot rail) {
        int count = rail.signalColorCount();
        if (count == 1) return Integer.toHexString(rail.signalColor(0));
        StringBuilder sb = new StringBuilder(count * 9);
        for (int i = 0; i < count; i++) {
            if (i > 0) sb.append(',');
            sb.append(Integer.toHexString(rail.signalColor(i)));
        }
        return sb.toString();
    }

    /** Formats MTR pipe-delimited multilingual names ({@code "中文|English||extra"}) into clean display text. */
    public static String cleanMtrName(String raw) {
        return MtrServiceIndex.clean(raw);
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
