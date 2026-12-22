package willow.train.hexie.compat.create.signal;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.graph.EdgePointType;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.simibubi.create.content.trains.signal.SignalBoundary;
import com.simibubi.create.content.trains.signal.TrackEdgePoint;
import com.simibubi.create.content.trains.station.GlobalStation;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import willow.train.hexie.compat.create.track.CreateTrackGraphBridge;
import willow.train.hexie.compat.create.track.CreateTrackGraphBridge.CreateEdgeRef;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.track.engine.ArcLengthTable;
import willow.train.hexie.track.engine.Direction;
import willow.train.hexie.track.engine.Id;
import willow.train.hexie.track.engine.SignalAnchor;
import willow.train.hexie.track.graph.TrackDirectorySync;
import willow.train.hexie.track.graph.TrackNetwork;
import willow.train.hexie.track.spi.StationDirectoryFeed.DoorSide;
import willow.train.hexie.track.spi.StationDirectoryFeed.StationAnchor;

/** Published stations and signal anchors indexed by their physical Create graph. Server thread only. */
final class CreatePointDirectory {
    private static final Id CREATE_SIGNAL_SYSTEM_ID = new Id("create", "signal");
    private static final long SIGNAL_ID_TAG_MASK = 0xFF00_0000_0000_0000L;
    private static final long CREATE_SIGNAL_ANCHOR_TAG = 0x7A00_0000_0000_0000L;
    private static final long SIGNAL_SEED = 0x9E37_79B9_7F4A_7C15L ^ 0x4352_4541_5445_5347L;

    private static final Map<UUID, Map<String, Anchors>> BY_GRAPH = new HashMap<>();

    private CreatePointDirectory() {}

    static void clear() {
        BY_GRAPH.clear();
    }

    private static final class Anchors {
        final Map<Long, SignalAnchor> signals = new LinkedHashMap<>();
        final Map<String, StationAnchor> stations = new LinkedHashMap<>();

        void add(Anchors part) {
            signals.putAll(part.signals);
            stations.putAll(part.stations);
        }
    }

    private static final class Edit {
        final Anchors before = new Anchors();
        final Anchors after = new Anchors();

        boolean publish(TrackNetwork net) {
            boolean changed = TrackDirectorySync.publishChanges(before.signals, after.signals,
                    net::removeSignalAnchors, net::updateSignalAnchors);
            changed |= TrackDirectorySync.publishChanges(before.stations, after.stations,
                    net::removeStations, net::updateStations);
            return changed;
        }
    }

    static void sync(Set<UUID> graphIds, Consumer<String> changed) {
        if (graphIds.isEmpty()) return;
        Map<String, Edit> edits = new HashMap<>();
        // Combine both sides before publishing. A station transferred by a split still has the same ID.
        for (UUID id : graphIds) {
            var previous = BY_GRAPH.remove(id);
            if (previous != null) {
                previous.forEach((dim, part) -> edits.computeIfAbsent(dim, k -> new Edit()).before.add(part));
            }
            TrackGraph graph = Create.RAILWAYS.trackNetworks.get(id);
            if (graph == null || graph.isEmpty()) continue;
            Map<String, Anchors> current = new HashMap<>();
            collectSignals(graph, current);
            collectStations(graph, current);
            if (current.isEmpty()) continue;
            BY_GRAPH.put(id, current);
            current.forEach((dim, part) -> edits.computeIfAbsent(dim, k -> new Edit()).after.add(part));
        }
        for (var entry : edits.entrySet()) {
            TrackNetwork net = NeoForgeHexieServerState.trackNetwork(entry.getKey());
            if (net != null && entry.getValue().publish(net)) changed.accept(entry.getKey());
        }
    }

    private record LocatedPoint(String dimension, long edgeId, CreateEdgeRef ref, double arcM) {}

    private static LocatedPoint locatePoint(TrackGraph graph, TrackEdgePoint point) {
        if (point == null || point.edgeLocation == null) return null;
        TrackNode a = graph.locateNode(point.edgeLocation.getFirst());
        TrackNode b = graph.locateNode(point.edgeLocation.getSecond());
        if (a == null || b == null) return null;
        var dimension = a.getLocation().getDimension();
        if (dimension == null || !dimension.equals(b.getLocation().getDimension())) return null;
        String dim = dimension.location().toString();

        var edge = CreateTrackGraphBridge.lookupHexieEdgeId(dim, a, b);
        if (edge.isEmpty()) return null;
        long id = edge.get();
        CreateEdgeRef ref = CreateTrackGraphBridge.lookupEdge(dim, id).orElse(null);
        if (ref == null || ref.graph() != graph) return null;
        return new LocatedPoint(dim, id, ref, pointArcLengthOnHexieEdge(dim, id, ref, point));
    }

    private static void collectSignals(TrackGraph graph, Map<String, Anchors> levels) {
        for (SignalBoundary signal : graph.getPoints(EdgePointType.SIGNAL)) {
            LocatedPoint point = locatePoint(graph, signal);
            if (point == null) continue;
            Map<Long, SignalAnchor> out = levels.computeIfAbsent(point.dimension(), k -> new Anchors()).signals;
            if (signal.canNavigateVia(point.ref().to())) addSignal(out, point, signal.id, Direction.FORWARD);
            if (signal.canNavigateVia(point.ref().from())) addSignal(out, point, signal.id, Direction.BACKWARD);
        }
    }

    private static void addSignal(Map<Long, SignalAnchor> out, LocatedPoint point, UUID signal, Direction facing) {
        long id = packSignalAnchorId(signal, facing);
        out.put(id, new SignalAnchor(id, CREATE_SIGNAL_SYSTEM_ID, point.edgeId(), point.arcM(), facing));
    }

    private static void collectStations(TrackGraph graph, Map<String, Anchors> levels) {
        for (GlobalStation station : graph.getPoints(EdgePointType.STATION)) {
            if (station == null || station.id == null) continue;
            LocatedPoint point = locatePoint(graph, station);
            if (point == null) continue;
            Direction facing = station.isPrimary(point.ref().to()) ? Direction.FORWARD : Direction.BACKWARD;
            String stationId = "create:" + station.id;
            double sM = point.arcM();
            var stations = levels.computeIfAbsent(point.dimension(), k -> new Anchors()).stations;
            stations.put(stationId, new StationAnchor(
                    stationId, station.name, "", Set.of(), point.edgeId(), sM, sM, sM, facing, DoorSide.BOTH));
        }
    }

    private static double pointArcLengthOnHexieEdge(
            String dim, long hexieEdgeId, CreateEdgeRef ref, TrackEdgePoint point) {
        TrackNetwork net = NeoForgeHexieServerState.trackNetwork(dim);
        var table = net != null && net.hasEdge(hexieEdgeId) ? net.arcLength(hexieEdgeId).table() : null;
        return pointArcLengthOnHexieEdge(ref, table == null ? ref.edge().getLength() : table.lengthM(), table, point);
    }

    static ArcLengthTable curveTable(String dimension, long edgeId, CreateEdgeRef ref) {
        if (!ref.edge().isTurn()) return null;
        TrackNetwork net = NeoForgeHexieServerState.trackNetwork(dimension);
        return net != null && net.hasEdge(edgeId) ? net.arcLength(edgeId).table() : null;
    }

    static double pointArcLengthOnHexieEdge(CreateEdgeRef ref, double hexieEdgeLen,
                                            ArcLengthTable table, TrackEdgePoint point) {
        double createLen = ref.edge().getLength();
        if (!Double.isFinite(createLen) || createLen <= 1e-9 || !Double.isFinite(hexieEdgeLen) || hexieEdgeLen <= 0.0) {
            return 0.0;
        }
        double createPos = point.getLocationOn(ref.edge());
        double canonicalPos = ref.edgeInverted() ? (createLen - createPos) : createPos;
        double frac = Math.clamp(canonicalPos / createLen, 0.0, 1.0);
        return table != null && ref.edge().isTurn() ? table.distanceAtSampleFraction(frac) : frac * hexieEdgeLen;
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
