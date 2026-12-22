package willow.train.hexie.compat.mtr.track;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.mtr.core.data.Platform;
import org.mtr.core.data.Position;
import org.mtr.core.data.Rail;
import org.mtr.core.data.RailMath;
import org.mtr.core.data.Route;
import org.mtr.core.data.RoutePlatformData;
import org.mtr.core.data.Station;
import org.mtr.core.data.TransportMode;
import org.mtr.core.data.TwoPositionsBase;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.tool.Angle;
import org.slf4j.Logger;
import willow.train.hexie.compat.mtr.mixin.RailColorsAccessor;
import willow.train.hexie.compat.mtr.mixin.RailSignalAccessor;
import willow.train.hexie.compat.mtr.mixin.MtrPlatformAccessor;
import willow.train.hexie.compat.mtr.mixin.MtrRouteStopAccessor;
import willow.train.hexie.compat.mtr.track.MtrSimulatorFeed.Frame;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.track.graph.TrackEdgeUpdates;
import willow.train.hexie.track.graph.TrackSampleRetries;
import willow.train.hexie.track.graph.TrackNetwork;
import willow.train.hexie.track.spi.EdgeAttributes;
import willow.train.hexie.track.spi.ExternalTrackSink;

/**
 * Pure SPI bridge synchronizing MTR 4.1 (Transport Simulation Core) {@link Rail} topology,
 * exact {@link RailMath} geometry + cant, and operational attributes into HeXie's per-dimension
 * Z1 {@link TrackNetwork} via {@link ExternalTrackSink}.
 *
 * <p>Uses dedicated high-byte ID namespaces ({@code 0x79} for MTR nodes, {@code 0x7A} for MTR edges,
 * {@code 0x78} for MTR signals) that never collide with Create ({@code 0x7B/7C/7D}),
 * StraightTrack ({@code 0x7E}), or {@code BlockPos.asLong()}.</p>
 *
 * <p>Strictly non-blocking across the TSC <-> Minecraft thread boundary: snapshots are captured on
 * each dimension's {@link Simulator} thread via {@link Simulator#run(Runnable)} and applied on the
 * MC server tick thread.</p>
 */
public final class MtrTrackGraphBridge {
    private static final Logger LOGGER = LogUtils.getLogger();

    public static final long TAG_MASK = 0xFF00_0000_0000_0000L;
    public static final long MTR_SIGNAL_TAG = 0x7800_0000_0000_0000L;
    public static final long MTR_NODE_TAG = 0x7900_0000_0000_0000L;
    public static final long MTR_EDGE_TAG = 0x7A00_0000_0000_0000L;

    private static final long NODE_SEED = 0x9E37_79B9_7F4A_7C15L ^ 0x4D54_5234_4E4F_4445L;
    private static final long EDGE_SEED = 0x9E37_79B9_7F4A_7C15L ^ 0x4D54_5234_4544_4745L;

    private static final int SNAPSHOT_POLL_INTERVAL_TICKS = 5;

    /** Immutable rail data captured safely on the TSC {@link Simulator} thread. */
    public record RailSnapshot(
            String railHexId,
            Position pos1,
            Position pos2,
            Angle angle1,
            Angle angle2,
            RailMath railMath,
            double lengthM,
            double speedLimit1Mps,
            double speedLimit2Mps,
            boolean isPlatform,
            boolean isSiding,
            boolean canTurnBack,
            boolean canAccelerate,
            int[] signalColors,
            long geometryDigest) {
        public RailSnapshot {
            signalColors = signalColors.clone();
        }

        @Override public int[] signalColors() { return signalColors.clone(); }

        public boolean hasSignals() { return signalColors.length != 0; }

        public int signalColorCount() { return signalColors.length; }

        public int signalColor(int index) { return signalColors[index]; }

        public boolean sameSignalColors(RailSnapshot other) {
            return Arrays.equals(signalColors, other.signalColors);
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (!(obj instanceof RailSnapshot other)) return false;
            return geometryDigest == other.geometryDigest
                    && Objects.equals(railHexId, other.railHexId)
                    && Objects.equals(pos1, other.pos1) && Objects.equals(pos2, other.pos2)
                    && angle1 == other.angle1 && angle2 == other.angle2
                    && Double.compare(lengthM, other.lengthM) == 0
                    && Double.compare(speedLimit1Mps, other.speedLimit1Mps) == 0
                    && Double.compare(speedLimit2Mps, other.speedLimit2Mps) == 0
                    && isPlatform == other.isPlatform && isSiding == other.isSiding
                    && canTurnBack == other.canTurnBack && canAccelerate == other.canAccelerate
                    && sameSignalColors(other);
        }

        @Override
        public int hashCode() {
            return Objects.hash(railHexId, pos1, pos2, angle1, angle2, lengthM, speedLimit1Mps, speedLimit2Mps,
                    isPlatform, isSiding, canTurnBack, canAccelerate, Arrays.hashCode(signalColors),
                    geometryDigest);
        }

        private boolean sameColors(RailColorsAccessor rail) {
            var colors = rail.hexie$signalColors();
            if (signalColors.length != colors.size()) return false;
            for (int i = 0; i < signalColors.length; i++) {
                if (signalColors[i] != (int) colors.getLong(i)) return false;
            }
            return true;
        }
    }

    /** Immutable platform data captured safely on the TSC {@link Simulator} thread. */
    public record PlatformSnapshot(
            long platformId,
            String platformName,
            long stationId,
            String stationName,
            String railHexId,
            long dwellTimeMillis,
            Set<Long> routeIds) {}

    /** Immutable station data captured safely on the TSC {@link Simulator} thread. */
    public record StationSnapshot(long stationId, String name, int colorRgb) {}

    /** Immutable route stop data captured safely on the TSC {@link Simulator} thread. */
    public record RouteStopSnapshot(long platformId, String customDestination) {}

    /** Immutable route data captured safely on the TSC {@link Simulator} thread. */
    public record RouteSnapshot(
            long routeId,
            String name,
            String routeNumber,
            int colorRgb,
            boolean hidden,
            boolean circular,
            List<RouteStopSnapshot> stops) {}

    /** Full atomic snapshot of one dimension's MTR {@link Simulator} state. */
    public record SimulatorSnapshot(
            String mcDimensionId,
            long sequence,
            long currentMillis,
            Set<String> editedRails,
            Map<String, RailSnapshot> railsByHexId,
            Map<String, RailSnapshot> signalRails,
            Map<Long, StationSnapshot> stationsById,
            Map<Long, PlatformSnapshot> platformsById,
            Map<Long, RouteSnapshot> routesById) {}

    /** Canonical HeXie-side reference for an active MTR edge in Z1 {@link TrackNetwork}. */
    public record MtrEdgeRef(
            String mcDimensionId,
            long hexieEdgeId,
            long fromNodeId,
            long toNodeId,
            String railHexId,
            Position fromPos,
            Position toPos,
            boolean reversed,
            RailMath railMath,
            double lengthM,
            double speedLimitFwdMps,
            double speedLimitBwdMps,
            boolean isPlatform,
            boolean isSiding,
            boolean canTurnBack,
            int[] signalColors) {
        public MtrEdgeRef {
            signalColors = signalColors.clone();
        }

        @Override public int[] signalColors() { return signalColors.clone(); }

        public double speedLimitMps(boolean forward) {
            return forward ? speedLimitFwdMps : speedLimitBwdMps;
        }
    }

    private record SyncedEdge(RailSnapshot source, MtrEdgeRef ref) {}

    private static final AtomicBoolean REGISTERED = new AtomicBoolean(false);
    private static final Map<String, Frame> APPLIED = new ConcurrentHashMap<>();
    private static final Map<String, SimulatorSnapshot> RECEIVED = new HashMap<>();
    private static final Map<String, TrackSampleRetries<RailSnapshot>> RETRIES = new HashMap<>();
    @FunctionalInterface
    public interface DirectoryListener {
        void sync(TrackNetwork network, SimulatorSnapshot previous, SimulatorSnapshot current);
    }

    private static DirectoryListener directoryListener;
    private static final Map<String, Map<Long, SyncedEdge>> SYNCED_EDGES_BY_DIM = new ConcurrentHashMap<>();
    private static final Map<String, Map<String, Long>> RAIL_HEX_TO_EDGE_ID_BY_DIM = new ConcurrentHashMap<>();

    private static int tickCounter = 0;
    private static volatile long syncGeneration = 0L;

    private MtrTrackGraphBridge() {}

    /** Registers NeoForge server lifecycle and tick hooks (idempotent). */
    public static void register(DirectoryListener onDirectoryChanged) {
        if (!REGISTERED.compareAndSet(false, true)) {
            return;
        }
        directoryListener = onDirectoryChanged;
        NeoForge.EVENT_BUS.addListener(MtrTrackGraphBridge::onServerStarted);
        NeoForge.EVENT_BUS.addListener(MtrTrackGraphBridge::onServerStopping);
        NeoForge.EVENT_BUS.addListener(MtrTrackGraphBridge::onLevelLoad);
        NeoForge.EVENT_BUS.addListener(MtrTrackGraphBridge::onServerTickPost);
    }

    public static long syncGeneration() {
        return syncGeneration;
    }

    public static boolean isMtrEdge(long hexieEdgeId) {
        return (hexieEdgeId & TAG_MASK) == MTR_EDGE_TAG;
    }

    public static boolean isMtrNode(long hexieNodeId) {
        return (hexieNodeId & TAG_MASK) == MTR_NODE_TAG;
    }

    public static boolean isMtrSignal(long hexieSignalId) {
        return (hexieSignalId & TAG_MASK) == MTR_SIGNAL_TAG;
    }

    /** Deterministic 64-bit node ID tagged with {@code 0x79}. */
    public static long nodeId(String mcDimensionId, Position pos) {
        Objects.requireNonNull(pos, "pos");
        String dim = MtrSimulatorAccess.normalizeMcDimension(mcDimensionId);
        long h = NODE_SEED;
        h = mixString(h, dim);
        h = mix64(h ^ pos.getX());
        h = mix64(h ^ pos.getY());
        h = mix64(h ^ pos.getZ());
        return MTR_NODE_TAG | (h & ~TAG_MASK);
    }

    /** Deterministic canonical 64-bit undirected edge ID tagged with {@code 0x7A}. */
    public static long edgeId(String mcDimensionId, Position a, Position b) {
        Objects.requireNonNull(a, "a");
        Objects.requireNonNull(b, "b");
        long idA = nodeId(mcDimensionId, a);
        long idB = nodeId(mcDimensionId, b);
        long low;
        long high;
        if (comparePositions(a, b) <= 0) {
            low = idA;
            high = idB;
        } else {
            low = idB;
            high = idA;
        }
        long h = EDGE_SEED;
        h = mixString(h, MtrSimulatorAccess.normalizeMcDimension(mcDimensionId));
        h = mix64(h ^ low);
        h = mix64(h ^ Long.rotateLeft(high, 17));
        return MTR_EDGE_TAG | (h & ~TAG_MASK);
    }

    public static Optional<SimulatorSnapshot> latestSnapshot(String mcDimensionId) {
        Frame frame = APPLIED.get(MtrSimulatorAccess.normalizeMcDimension(mcDimensionId));
        return frame == null ? Optional.empty() : Optional.of(frame.tracks());
    }

    /** Current and reserved signal colors, published independently of static track snapshots. */
    public static Map<Long, Long> blockedColors(String dimension, String railHexId) {
        Frame frame = APPLIED.get(dimension);
        return frame == null ? Map.of() : frame.occupied().getOrDefault(railHexId, Map.of());
    }

    static RailSnapshot rail(String dimension, long id) {
        var map = SYNCED_EDGES_BY_DIM.get(dimension);
        SyncedEdge edge = map == null ? null : map.get(id);
        return edge == null ? null : edge.source;
    }

    public static Optional<MtrEdgeRef> lookupEdge(String mcDimensionId, long hexieEdgeId) {
        Map<Long, SyncedEdge> map = SYNCED_EDGES_BY_DIM.get(MtrSimulatorAccess.normalizeMcDimension(mcDimensionId));
        if (map == null) return Optional.empty();
        SyncedEdge se = map.get(hexieEdgeId);
        return se != null ? Optional.ofNullable(se.ref) : Optional.empty();
    }

    public static Optional<Long> lookupHexieEdgeId(String mcDimensionId, String railHexId) {
        if (railHexId == null || railHexId.isEmpty()) return Optional.empty();
        Map<String, Long> map = RAIL_HEX_TO_EDGE_ID_BY_DIM.get(MtrSimulatorAccess.normalizeMcDimension(mcDimensionId));
        return map != null ? Optional.ofNullable(map.get(railHexId)) : Optional.empty();
    }

    public static Map<Long, MtrEdgeRef> snapshotSyncedEdges(String mcDimensionId) {
        Map<Long, SyncedEdge> map = SYNCED_EDGES_BY_DIM.get(MtrSimulatorAccess.normalizeMcDimension(mcDimensionId));
        if (map == null || map.isEmpty()) return Map.of();
        Map<Long, MtrEdgeRef> out = new LinkedHashMap<>(map.size());
        for (var e : map.entrySet()) {
            MtrEdgeRef ref = e.getValue().ref;
            if (ref != null) out.put(e.getKey(), ref);
        }
        return out;
    }

    private static void onServerStarted(ServerStartedEvent event) {
        clearState();
        MtrSimulatorFeed.schedule();
    }

    private static void onServerStopping(ServerStoppingEvent event) {
        clearState();
    }

    private static void clearState() {
        MtrSimulatorFeed.clear();
        APPLIED.clear();
        RECEIVED.clear();
        RETRIES.clear();
        syncGeneration = 0L;
        SYNCED_EDGES_BY_DIM.clear();
        RAIL_HEX_TO_EDGE_ID_BY_DIM.clear();
        tickCounter = 0;
    }

    private static void onLevelLoad(LevelEvent.Load event) {
        if (event.getLevel() instanceof ServerLevel) MtrSimulatorFeed.levelAvailable();
    }

    private static void onServerTickPost(ServerTickEvent.Post event) {
        boolean retry = false;
        if (++tickCounter == SNAPSHOT_POLL_INTERVAL_TICKS) {
            tickCounter = 0;
            MtrSimulatorFeed.schedule();
            retry = !RETRIES.isEmpty();
        }
        if (MtrSimulatorFeed.takeChanges() || retry) applyPendingSnapshots(event.getServer(), retry);
    }

    private static boolean isTrainRail(Rail rail) {
        if (rail == null || rail.getTransportMode() != TransportMode.TRAIN || !rail.isValid()) return false;
        double length = rail.railMath.getLength();
        return Double.isFinite(length) && length > 1e-4;
    }

    /** Executes strictly on the TSC {@link Simulator} thread; never touches Minecraft {@link ServerLevel}. */
    private static RailSnapshot snapshotRail(Rail rail, RailSnapshot old) {
        if (!isTrainRail(rail)) return null;
        RailMath math = rail.railMath;
        RailSignalAccessor acc = (RailSignalAccessor) (Object) rail;
        String hexId = rail.getHexId();
        // MTR replaces RailMath for geometry/limit edits, but can edit the colors in place.
        if (old != null && old.railMath == math && old.sameColors((RailColorsAccessor) (Object) rail)) {
            return old;
        }
        Position p1 = acc.hexie$getPosition1();
        Position p2 = acc.hexie$getPosition2();
        if (p1 == null || p2 == null || p1.equals(p2)) return null;
        double len = math.getLength();

        // RailMath and both boolean speed queries already use Position.compareTo order.
        // The raw saved endpoints can be reversed independently of that canonical direction.
        if (comparePositions(p1, p2) > 0) {
            Position swap = p1;
            p1 = p2;
            p2 = swap;
        }
        double v1 = rail.getSpeedLimitMetersPerMillisecond(false) * 1000.0;
        double v2 = rail.getSpeedLimitMetersPerMillisecond(true) * 1000.0;
        int[] signalColors = MtrTrackGeometry.copySignalColors(rail);

        long geometry = old != null && old.railMath == math
                ? old.geometryDigest : computeRailGeomDigest(p1, p2, len, rail);
        return new RailSnapshot(hexId, p1, p2, rail.getStartAngle(false),
                rail.getStartAngle(true), math, len, v1, v2,
                rail.isPlatform(), rail.isSiding(), rail.canTurnBack(), rail.canAccelerate(),
                signalColors, geometry);
    }

    static SimulatorSnapshot captureSnapshotOnSimulatorThread(String mcDim, Simulator sim, SimulatorSnapshot prev,
            Map<String, RailSignalAccessor> signals, Map<String, Rail> edits, boolean directoryDirty) {
        Map<String, RailSnapshot> prior = prev == null ? Map.of() : prev.railsByHexId;
        Map<String, RailSnapshot> rails = prior;
        if (edits == null) {
            signals.clear();
            rails = HashMap.newHashMap(sim.rails.size());
            for (Rail rail : sim.rails) {
                String id = rail.getHexId();
                var item = snapshotRail(rail, prior.get(id));
                if (item == null) continue;
                rails.put(id, item);
                if (item.hasSignals()) signals.put(id, (RailSignalAccessor) (Object) rail);
            }
            if (rails.isEmpty() && prior.isEmpty()) rails = prior;
        } else {
            for (var edit : edits.entrySet()) {
                String id = edit.getKey();
                Rail rail = edit.getValue();
                var old = prior.get(id);
                var item = snapshotRail(rail, old);
                if (item != null && item.hasSignals()) signals.put(id, (RailSignalAccessor) (Object) rail);
                else signals.remove(id);
                if (item == old) continue;
                if (rails == prior) rails = new HashMap<>(prior);
                if (item == null) rails.remove(id);
                else rails.put(id, item);
            }
        }

        boolean sameRails = prev != null && rails == prior;
        Map<String, RailSnapshot> signalRails;
        if (sameRails) {
            signalRails = prev.signalRails;
        } else {
            var signalled = new LinkedHashMap<String, RailSnapshot>();
            for (String id : signals.keySet()) signalled.put(id, rails.get(id));
            signalRails = prev != null && prev.signalRails.equals(signalled) ? prev.signalRails : Map.copyOf(signalled);
            rails = Collections.unmodifiableMap(rails);
        }
        Set<String> editedRails = sameRails || edits == null ? Set.of() : Set.copyOf(edits.keySet());
        if (!directoryDirty) {
            return sameRails ? prev : new SimulatorSnapshot(mcDim, prev.sequence + 1, sim.getCurrentMillis(),
                    editedRails, rails, signalRails, prev.stationsById, prev.platformsById, prev.routesById);
        }

        Map<Long, StationSnapshot> stationsById = new LinkedHashMap<>();
        for (Station st : sim.stations) {
            if (st == null || !st.isValid()) continue;
            stationsById.put(st.getId(), new StationSnapshot(st.getId(), safeStr(st.getName()), st.getColor()));
        }

        Map<Long, Set<Long>> services = new HashMap<>();
        Map<Long, RouteSnapshot> routesById = new LinkedHashMap<>();
        for (Route route : sim.routes) {
            if (route == null || !route.isValid() || route.getTransportMode() != TransportMode.TRAIN) continue;
            List<RouteStopSnapshot> stops = new ArrayList<>();
            for (RoutePlatformData rpd : route.getRoutePlatforms()) {
                if (rpd == null) continue;
                long platformId = ((MtrRouteStopAccessor) (Object) rpd).hexie$platformId();
                stops.add(new RouteStopSnapshot(platformId, safeStr(rpd.getCustomDestination())));
                if (!route.getHidden()) services.computeIfAbsent(platformId, id -> new LinkedHashSet<>()).add(route.getId());
            }
            routesById.put(route.getId(), new RouteSnapshot(
                    route.getId(),
                    safeStr(route.getName()),
                    safeStr(route.getRouteNumber()),
                    route.getColor(),
                    route.getHidden(),
                    route.getCircularState() != Route.CircularState.NONE,
                    List.copyOf(stops)));
        }

        Map<Long, PlatformSnapshot> platformsById = new LinkedHashMap<>();
        for (Platform pf : sim.platforms) {
            if (pf == null || !pf.isValid() || pf.getTransportMode() != TransportMode.TRAIN) continue;
            MtrPlatformAccessor ends = (MtrPlatformAccessor) (Object) pf;
            String railHexId = pf.rail == null
                    ? TwoPositionsBase.getHexId(ends.hexie$position1(), ends.hexie$position2()) : pf.rail.getHexId();
            StationSnapshot area = pf.area == null ? null : stationsById.get(pf.area.getId());
            long stationId = area == null ? 0L : area.stationId();
            String stationName = area == null ? "" : area.name();
            Set<Long> routeIds = services.getOrDefault(pf.getId(), Set.of());
            platformsById.put(pf.getId(), new PlatformSnapshot(
                    pf.getId(),
                    safeStr(pf.getName()),
                    stationId,
                    stationName,
                    railHexId,
                    pf.getDwellTime(),
                    Set.copyOf(routeIds)));
        }

        boolean sameStations = prev != null && prev.stationsById.equals(stationsById);
        boolean samePlatforms = prev != null && prev.platformsById.equals(platformsById);
        boolean sameRoutes = prev != null && prev.routesById.equals(routesById);
        if (sameRails && sameStations && samePlatforms && sameRoutes) return prev;

        return new SimulatorSnapshot(mcDim, prev == null ? 1L : prev.sequence + 1, sim.getCurrentMillis(),
                editedRails, rails, signalRails,
                sameStations ? prev.stationsById : Map.copyOf(stationsById),
                samePlatforms ? prev.platformsById : Map.copyOf(platformsById),
                sameRoutes ? prev.routesById : Map.copyOf(routesById));
    }

    private static void applyPendingSnapshots(MinecraftServer server, boolean retryDue) {
        for (ServerLevel level : server.getAllLevels()) {
            String dim = level.dimension().location().toString();
            Frame next = MtrSimulatorFeed.latest(dim);
            Frame previous = APPLIED.get(dim);
            if (next == null) continue;
            SimulatorSnapshot snap = next.tracks();
            SimulatorSnapshot received = RECEIVED.get(dim);
            boolean railsChanged = received == null || received.railsByHexId != snap.railsByHexId;
            var pending = RETRIES.get(dim);
            List<RailSnapshot> due = null;
            if (retryDue && pending != null && !railsChanged) {
                List<RailSnapshot> collected = new ArrayList<>();
                pending.collectDue((id, rail) -> collected.add(rail));
                if (!collected.isEmpty()) due = collected;
            }
            if (received != snap || due != null) {
                TrackNetwork net = NeoForgeHexieServerState.trackNetwork(level);
                if (net == null) continue;
                if (railsChanged || due != null) {
                    boolean changed = reconcileDimensionRails(net, NeoForgeHexieServerState.externalTrackSink(level),
                            snap, received, due);
                    if (changed) syncGeneration++;
                    if (!changed && received == snap) {
                        if (previous.occupied() != next.occupied()) {
                            APPLIED.put(dim, new Frame(previous.tracks(), next.occupied()));
                        }
                        continue;
                    }
                }
                // A directory may only point at edges already installed in this dimension.
                SimulatorSnapshot visible = RETRIES.containsKey(dim) ? sampledSnapshot(snap) : snap;
                directoryListener.sync(net, previous == null ? null : previous.tracks(), visible);
                RECEIVED.put(dim, snap);
                APPLIED.put(dim, visible == snap ? next : new Frame(visible, next.occupied()));
            } else if (previous.occupied() != next.occupied()) {
                APPLIED.put(dim, previous.tracks() == snap ? next : new Frame(previous.tracks(), next.occupied()));
            }
        }
    }

    /** During recovery the public rail directory must match the geometry that actually made it into the graph. */
    private static SimulatorSnapshot sampledSnapshot(SimulatorSnapshot snap) {
        Map<String, RailSnapshot> rails = new HashMap<>();
        Map<String, RailSnapshot> signals = new HashMap<>();
        for (SyncedEdge edge : SYNCED_EDGES_BY_DIM.get(snap.mcDimensionId).values()) {
            RailSnapshot rail = edge.source;
            rails.put(rail.railHexId, rail);
            if (rail.hasSignals()) signals.put(rail.railHexId, rail);
        }
        return new SimulatorSnapshot(snap.mcDimensionId, snap.sequence, snap.currentMillis, Set.of(),
                Collections.unmodifiableMap(rails), Collections.unmodifiableMap(signals),
                snap.stationsById, snap.platformsById, snap.routesById);
    }

    private static boolean reconcileDimensionRails(TrackNetwork net, ExternalTrackSink sink, SimulatorSnapshot snap,
                                                   SimulatorSnapshot received, Collection<RailSnapshot> due) {
        String dim = snap.mcDimensionId();
        Map<Long, SyncedEdge> synced = SYNCED_EDGES_BY_DIM.computeIfAbsent(dim, k -> new ConcurrentHashMap<>());
        Map<String, Long> hexToEdge = RAIL_HEX_TO_EDGE_ID_BY_DIM.computeIfAbsent(dim, k -> new ConcurrentHashMap<>());
        TrackEdgeUpdates updates = new TrackEdgeUpdates(net.graph());
        Map<Long, EdgeAttributes> attributes = new LinkedHashMap<>();
        Map<Long, SyncedEdge> changed = new LinkedHashMap<>();
        boolean initial = received == null;
        // If a level was offline for several snapshots, reconcile against the latest complete index.
        boolean incremental = !initial && snap.sequence == received.sequence + 1 && !snap.editedRails.isEmpty();
        Set<Long> removed = new LinkedHashSet<>();
        Collection<RailSnapshot> work;
        if (due != null) {
            work = due;
        } else if (incremental) {
            work = new ArrayList<>(snap.editedRails.size());
            var pending = RETRIES.get(dim);
            for (String hex : snap.editedRails) {
                var rail = snap.railsByHexId.get(hex);
                var before = received.railsByHexId.get(hex);
                if (rail == before) continue;
                if (before != null) {
                    Long id = hexToEdge.get(hex);
                    if (id == null) id = edgeId(dim, before.pos1, before.pos2);
                    if (pending != null) pending.discard(id);
                    if (rail == null) removed.add(id);
                }
                if (rail != null) work.add(rail);
            }
        } else {
            RETRIES.remove(dim);
            work = snap.railsByHexId.values();
            hexToEdge.forEach((hex, id) -> {
                if (!snap.railsByHexId.containsKey(hex)) removed.add(id);
            });
        }

        Set<Long> failedOnLoad = null;
        for (RailSnapshot rail : work) {
            Long known = hexToEdge.get(rail.railHexId());
            SyncedEdge previous = known == null ? null : synced.get(known);
            if (previous != null && previous.source == rail && net.hasEdge(known)) continue;
            long id = known == null ? edgeId(dim, rail.pos1(), rail.pos2()) : known;
            MtrEdgeRef ref = edgeRef(dim, id, rail);
            if (previous == null || !net.hasEdge(id) || previous.source.geometryDigest() != rail.geometryDigest()) {
                try {
                    updates.replaceIfChanged(MtrTrackGeometry.sampleToEdgeGeometry(id, ref.fromNodeId(),
                            ref.toNodeId(), 1L, ref.railMath(), ref.reversed()));
                } catch (RuntimeException ex) {
                    if (initial) {
                        if (failedOnLoad == null) failedOnLoad = new LinkedHashSet<>();
                        failedOnLoad.add(id);
                    }
                    if (RETRIES.computeIfAbsent(dim, k -> new TrackSampleRetries<>()).failed(id, rail)) {
                        LOGGER.warn("MTR rail {} in {} could not be sampled, keeping it pending", rail.railHexId(), dim, ex);
                    }
                    continue;
                }
            }
            EdgeAttributes attrs = MtrTrackGeometry.buildEdgeAttributes(
                    rail.speedLimit1Mps(), rail.speedLimit2Mps(), rail.isPlatform(), rail.isSiding(),
                    rail.canTurnBack(), rail.canAccelerate(), rail.signalColors, ref.reversed());
            if (!attrs.equals(net.edgeAttributes(id))) attributes.put(id, attrs);
            changed.put(id, new SyncedEdge(rail, ref));
        }
        if (failedOnLoad != null) failedOnLoad.addAll(changed.keySet());
        updates.removeMissing(removed, failedOnLoad == null ? changed.keySet() : failedOnLoad,
                initial, MtrTrackGraphBridge::isMtrEdge);
        updates.applyTo(sink);
        attributes.forEach(sink::setEdgeAttributes);
        for (long id : removed) {
            var old = synced.remove(id);
            if (old != null) hexToEdge.remove(old.ref.railHexId());
        }
        synced.putAll(changed);
        changed.forEach((id, edge) -> hexToEdge.put(edge.ref().railHexId(), id));
        var pending = RETRIES.get(dim);
        if (pending != null) {
            if (due != null) changed.keySet().forEach(pending::discard);
            if (pending.isEmpty()) RETRIES.remove(dim);
        }
        return !changed.isEmpty() || !removed.isEmpty() || initial;
    }

    private static MtrEdgeRef edgeRef(String dim, long id, RailSnapshot rail) {
        Position from = rail.pos1();
        Position to = rail.pos2();
        return new MtrEdgeRef(dim, id, nodeId(dim, from), nodeId(dim, to), rail.railHexId(),
                from, to, false, rail.railMath(), rail.lengthM(), rail.speedLimit1Mps(), rail.speedLimit2Mps(),
                rail.isPlatform(), rail.isSiding(), rail.canTurnBack(), rail.signalColors);
    }

    private static long computeRailGeomDigest(Position p1, Position p2, double len, Rail rail) {
        RailMath math = rail.railMath;
        long h = 0x517C_C1B7_2722_0A95L;
        h = mix64(h ^ p1.getX());
        h = mix64(h ^ p1.getY());
        h = mix64(h ^ p1.getZ());
        h = mix64(h ^ p2.getX());
        h = mix64(h ^ p2.getY());
        h = mix64(h ^ p2.getZ());
        h = mix64(h ^ Double.doubleToLongBits(len));
        h = mix64(h ^ math.getShape().ordinal());
        h = mix64(h ^ Double.doubleToLongBits(math.getVerticalRadius()));
        h = mix64(h ^ rail.getStartAngle(false).ordinal());
        h = mix64(h ^ rail.getStartAngle(true).ordinal());
        // A cant edit can leave the endpoints and midpoint unchanged.
        for (var point : MtrTrackGeometry.tiltPoints(math)) {
            h = mix64(h ^ Double.doubleToLongBits(point.leftDouble()));
            h = mix64(h ^ Double.doubleToLongBits(point.rightDouble()));
        }
        return h;
    }

    public static int comparePositions(Position a, Position b) {
        return a.compareTo(b);
    }

    private static String safeStr(String s) {
        return s == null ? "" : s;
    }

    private static long mixString(long h, String value) {
        for (int i = 0; i < value.length(); i++) {
            h = mix64(h ^ value.charAt(i));
        }
        return mix64(h ^ value.length());
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58_476D_1CE4_E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D0_49BB_1331_11EBL;
        return z ^ (z >>> 31);
    }
}
