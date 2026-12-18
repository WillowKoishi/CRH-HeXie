package willow.train.hexie.compat.mtr.track;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.Arrays;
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
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.common.NeoForge;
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
import org.mtr.core.simulation.Simulator;
import org.mtr.libraries.it.unimi.dsi.fastutil.longs.Long2LongAVLTreeMap;
import org.mtr.libraries.it.unimi.dsi.fastutil.longs.Long2LongMap;
import org.slf4j.Logger;
import willow.train.hexie.compat.mtr.mixin.RailSignalAccessor;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.track.graph.TrackEdgeUpdates;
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
            RailMath railMath,
            double lengthM,
            double speedLimit1Mps,
            double speedLimit2Mps,
            boolean isPlatform,
            boolean isSiding,
            boolean canTurnBack,
            boolean canAccelerate,
            int[] signalColors,
            Map<Long, Long> blockedColorToVehicleId,
            long geometryDigest) {
        public RailSnapshot {
            signalColors = signalColors.clone();
            blockedColorToVehicleId = Map.copyOf(blockedColorToVehicleId);
        }

        @Override public int[] signalColors() { return signalColors.clone(); }

        public boolean hasSignals() { return signalColors.length != 0; }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (!(obj instanceof RailSnapshot other)) return false;
            return geometryDigest == other.geometryDigest
                    && Objects.equals(railHexId, other.railHexId)
                    && Objects.equals(pos1, other.pos1) && Objects.equals(pos2, other.pos2)
                    && Objects.equals(railMath, other.railMath)
                    && Double.compare(lengthM, other.lengthM) == 0
                    && Double.compare(speedLimit1Mps, other.speedLimit1Mps) == 0
                    && Double.compare(speedLimit2Mps, other.speedLimit2Mps) == 0
                    && isPlatform == other.isPlatform && isSiding == other.isSiding
                    && canTurnBack == other.canTurnBack && canAccelerate == other.canAccelerate
                    && Arrays.equals(signalColors, other.signalColors)
                    && blockedColorToVehicleId.equals(other.blockedColorToVehicleId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(railHexId, pos1, pos2, railMath, lengthM, speedLimit1Mps, speedLimit2Mps,
                    isPlatform, isSiding, canTurnBack, canAccelerate, Arrays.hashCode(signalColors),
                    blockedColorToVehicleId, geometryDigest);
        }

        /** Operational changes refresh the directory and attributes, occupancy alone does not. */
        private long topologyDigest() {
            long h = mixString(geometryDigest, railHexId);
            h = mix64(h ^ Double.doubleToLongBits(speedLimit1Mps));
            h = mix64(h ^ Double.doubleToLongBits(speedLimit2Mps));
            long flags = (isPlatform ? 1L : 0L) | (isSiding ? 2L : 0L)
                    | (canTurnBack ? 4L : 0L) | (canAccelerate ? 8L : 0L);
            h = mix64(h ^ flags);
            for (int color : signalColors) h = mix64(h ^ color);
            return mix64(h ^ signalColors.length);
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
            long railTopologyDigest,
            Map<String, RailSnapshot> railsByHexId,
            Map<Long, StationSnapshot> stationsById,
            Map<Long, PlatformSnapshot> platformsById,
            Map<Long, RouteSnapshot> routesById) {
        public boolean sameDirectory(SimulatorSnapshot other) {
            return other != null && railTopologyDigest == other.railTopologyDigest
                    && stationsById.equals(other.stationsById)
                    && platformsById.equals(other.platformsById)
                    && routesById.equals(other.routesById);
        }
    }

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

    private record SyncedEdge(long geometryDigest, MtrEdgeRef ref) {}

    private static final AtomicBoolean REGISTERED = new AtomicBoolean(false);
    private static final AtomicLong SNAPSHOT_SEQ = new AtomicLong(0L);
    private static final Map<String, AtomicBoolean> POLL_IN_FLIGHT_BY_DIM = new ConcurrentHashMap<>();
    private static final Map<String, SimulatorSnapshot> LATEST_SNAPSHOTS_BY_DIM = new ConcurrentHashMap<>();
    private static final Map<String, Long> APPLIED_RAIL_DIGEST_BY_DIM = new ConcurrentHashMap<>();
    private static final Map<String, Map<Long, SyncedEdge>> SYNCED_EDGES_BY_DIM = new ConcurrentHashMap<>();
    private static final Map<String, Map<String, Long>> RAIL_HEX_TO_EDGE_ID_BY_DIM = new ConcurrentHashMap<>();
    private static final Set<String> INITIALIZED_DIMS = ConcurrentHashMap.newKeySet();

    private static int tickCounter = 0;
    private static volatile long syncGeneration = 0L;

    private MtrTrackGraphBridge() {}

    /** Registers NeoForge server lifecycle and tick hooks (idempotent). */
    public static void register() {
        if (!REGISTERED.compareAndSet(false, true)) {
            return;
        }
        NeoForge.EVENT_BUS.addListener(MtrTrackGraphBridge::onServerStarted);
        NeoForge.EVENT_BUS.addListener(MtrTrackGraphBridge::onServerStopping);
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
        return Optional.ofNullable(LATEST_SNAPSHOTS_BY_DIM.get(MtrSimulatorAccess.normalizeMcDimension(mcDimensionId)));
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
        scheduleSnapshotPolls(event.getServer());
    }

    private static void onServerStopping(ServerStoppingEvent event) {
        clearState();
    }

    private static void clearState() {
        POLL_IN_FLIGHT_BY_DIM.clear();
        LATEST_SNAPSHOTS_BY_DIM.clear();
        APPLIED_RAIL_DIGEST_BY_DIM.clear();
        SYNCED_EDGES_BY_DIM.clear();
        RAIL_HEX_TO_EDGE_ID_BY_DIM.clear();
        INITIALIZED_DIMS.clear();
        tickCounter = 0;
    }

    private static void onServerTickPost(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (server == null) return;
        tickCounter++;
        if (tickCounter == 1 || (tickCounter % SNAPSHOT_POLL_INTERVAL_TICKS) == 0) {
            scheduleSnapshotPolls(server);
        }
        applyPendingSnapshots(server);
    }

    private static void scheduleSnapshotPolls(MinecraftServer server) {
        if (server == null) return;
        for (Simulator simulator : MtrSimulatorAccess.activeSimulators()) {
            if (simulator == null) continue;
            String mcDim = MtrSimulatorAccess.toMcDimensionId(simulator.dimension);
            AtomicBoolean inFlight = POLL_IN_FLIGHT_BY_DIM.computeIfAbsent(mcDim, k -> new AtomicBoolean(false));
            if (!inFlight.compareAndSet(false, true)) {
                continue;
            }
            simulator.run(() -> {
                try {
                    SimulatorSnapshot snap = captureSnapshotOnSimulatorThread(mcDim, simulator);
                    LATEST_SNAPSHOTS_BY_DIM.put(mcDim, snap);
                } catch (Throwable t) {
                    LOGGER.debug("HeXie MTR snapshot capture failed for {}", mcDim, t);
                } finally {
                    inFlight.set(false);
                }
            });
        }
    }

    /** Executes strictly on the TSC {@link Simulator} thread; never touches Minecraft {@link ServerLevel}. */
    private static SimulatorSnapshot captureSnapshotOnSimulatorThread(String mcDim, Simulator sim) {
        Map<String, RailSnapshot> railsByHexId = new LinkedHashMap<>();
        long railDigest = 1469598103934665603L;

        for (Rail rail : sim.rails) {
            if (rail == null || !rail.isValid() || rail.getTransportMode() != TransportMode.TRAIN) {
                continue;
            }
            RailMath math = rail.railMath;
            if (math == null) continue;
            double len = math.getLength();
            if (!Double.isFinite(len) || len <= 1e-4) continue;

            RailSignalAccessor acc = (RailSignalAccessor) (Object) rail;
            Position p1 = acc.hexie$getPosition1();
            Position p2 = acc.hexie$getPosition2();
            if (p1 == null || p2 == null || p1.equals(p2)) continue;

            String hexId = rail.getHexId();
            double v1 = rail.getSpeedLimitMetersPerMillisecond(false) * 1000.0;
            double v2 = rail.getSpeedLimitMetersPerMillisecond(true) * 1000.0;
            int[] signalColors = MtrTrackGeometry.copySignalColors(rail);

            // Capture live blocked signal color -> occupying vehicleId map from both Current & Old tables.
            Map<Long, Long> blockedMap = captureBlockedColors(acc);

            RailSnapshot snapshot = new RailSnapshot(hexId, p1, p2, math, len, v1, v2,
                    rail.isPlatform(), rail.isSiding(), rail.canTurnBack(), rail.canAccelerate(),
                    signalColors, blockedMap, computeRailGeomDigest(p1, p2, len, math));
            railDigest += snapshot.topologyDigest();
            railsByHexId.put(hexId, snapshot);
        }

        Map<Long, StationSnapshot> stationsById = new LinkedHashMap<>();
        for (Station st : sim.stations) {
            if (st == null || !st.isValid()) continue;
            stationsById.put(st.getId(), new StationSnapshot(st.getId(), safeStr(st.getName()), st.getColor()));
        }

        Map<Long, PlatformSnapshot> platformsById = new LinkedHashMap<>();
        for (Platform pf : sim.platforms) {
            if (pf == null || !pf.isValid() || pf.getTransportMode() != TransportMode.TRAIN) continue;
            String railHexId = pf.rail != null ? pf.rail.getHexId() : "";
            long stationId = pf.area != null ? pf.area.getId() : 0L;
            String stationName = pf.area != null ? safeStr(pf.area.getName()) : safeStr(pf.getStationName());
            Set<Long> routeIds = new LinkedHashSet<>();
            if (pf.routes != null) {
                for (Route r : pf.routes) {
                    if (r != null) routeIds.add(r.getId());
                }
            }
            platformsById.put(pf.getId(), new PlatformSnapshot(
                    pf.getId(),
                    safeStr(pf.getName()),
                    stationId,
                    stationName,
                    railHexId,
                    pf.getDwellTime(),
                    Set.copyOf(routeIds)));
        }

        Map<Long, RouteSnapshot> routesById = new LinkedHashMap<>();
        for (Route route : sim.routes) {
            if (route == null || !route.isValid() || route.getTransportMode() != TransportMode.TRAIN) continue;
            List<RouteStopSnapshot> stops = new ArrayList<>();
            for (RoutePlatformData rpd : route.getRoutePlatforms()) {
                if (rpd == null) continue;
                Platform p = rpd.getPlatform();
                if (p == null) continue;
                stops.add(new RouteStopSnapshot(p.getId(), safeStr(rpd.getCustomDestination())));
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

        SimulatorSnapshot prev = LATEST_SNAPSHOTS_BY_DIM.get(mcDim);
        if (prev != null && prev.railTopologyDigest() == railDigest
                && prev.railsByHexId().equals(railsByHexId)
                && prev.stationsById().equals(stationsById)
                && prev.platformsById().equals(platformsById)
                && prev.routesById().equals(routesById)) {
            return prev;
        }
        return new SimulatorSnapshot(mcDim, SNAPSHOT_SEQ.incrementAndGet(), sim.getCurrentMillis(), railDigest,
                Map.copyOf(railsByHexId), Map.copyOf(stationsById), Map.copyOf(platformsById), Map.copyOf(routesById));
    }

    private static Map<Long, Long> captureBlockedColors(RailSignalAccessor acc) {
        Long2LongAVLTreeMap cur = acc.hexie$getCurrentlyBlockedVehicleIds();
        Long2LongAVLTreeMap curOld = acc.hexie$getCurrentlyBlockedVehicleIdsOld();
        Long2LongAVLTreeMap pre = acc.hexie$getPreBlockedVehicleIds();
        Long2LongAVLTreeMap preOld = acc.hexie$getPreBlockedVehicleIdsOld();
        int size = sizeOf(cur) + sizeOf(curOld) + sizeOf(pre) + sizeOf(preOld);
        if (size == 0) {
            return Map.of();
        }
        Map<Long, Long> out = new HashMap<>(size);
        // Priority: current occupancy overrides old/pre-reserved entries.
        putAllColorEntries(out, preOld);
        putAllColorEntries(out, pre);
        putAllColorEntries(out, curOld);
        putAllColorEntries(out, cur);
        return out; // RailSnapshot makes the immutable copy.
    }

    private static int sizeOf(Long2LongAVLTreeMap m) {
        return m == null ? 0 : m.size();
    }

    private static void putAllColorEntries(Map<Long, Long> dest, Long2LongAVLTreeMap src) {
        if (src == null || src.isEmpty()) return;
        for (Long2LongMap.Entry e : src.long2LongEntrySet()) {
            dest.put(e.getLongKey(), e.getLongValue());
        }
    }

    /** Directory publication may observe a newer simulator snapshot before its edges are installed. */
    public static boolean railsApplied(SimulatorSnapshot snapshot) {
        Long applied = APPLIED_RAIL_DIGEST_BY_DIM.get(snapshot.mcDimensionId());
        return applied != null && applied == snapshot.railTopologyDigest();
    }

    private static void applyPendingSnapshots(MinecraftServer server) {
        for (ServerLevel level : server.getAllLevels()) {
            String dim = level.dimension().location().toString();
            SimulatorSnapshot snap = LATEST_SNAPSHOTS_BY_DIM.get(dim);
            if (snap == null || railsApplied(snap)) continue;
            TrackNetwork net = NeoForgeHexieServerState.trackNetwork(level);
            if (net == null) continue;
            reconcileDimensionRails(net, NeoForgeHexieServerState.externalTrackSink(level), snap);
            APPLIED_RAIL_DIGEST_BY_DIM.put(dim, snap.railTopologyDigest());
            syncGeneration++;
        }
    }

    private static void reconcileDimensionRails(TrackNetwork net, ExternalTrackSink sink, SimulatorSnapshot snap) {
        String dim = snap.mcDimensionId();
        Map<Long, SyncedEdge> synced = SYNCED_EDGES_BY_DIM.computeIfAbsent(dim, k -> new ConcurrentHashMap<>());
        Map<String, Long> hexToEdge = RAIL_HEX_TO_EDGE_ID_BY_DIM.computeIfAbsent(dim, k -> new ConcurrentHashMap<>());
        Map<Long, RailSnapshot> desired = new LinkedHashMap<>();
        for (RailSnapshot rail : snap.railsByHexId().values()) {
            desired.put(edgeId(dim, rail.pos1(), rail.pos2()), rail);
        }

        TrackEdgeUpdates updates = new TrackEdgeUpdates(net.graph());
        updates.removeMissing(synced.keySet(), desired.keySet(), INITIALIZED_DIMS.add(dim), MtrTrackGraphBridge::isMtrEdge);
        Map<Long, EdgeAttributes> attributes = new LinkedHashMap<>();
        Map<Long, SyncedEdge> changed = new LinkedHashMap<>();
        for (var entry : desired.entrySet()) {
            long id = entry.getKey();
            RailSnapshot rail = entry.getValue();
            MtrEdgeRef ref = edgeRef(dim, id, rail);
            SyncedEdge previous = synced.get(id);
            if (previous == null || !net.hasEdge(id) || previous.geometryDigest() != rail.geometryDigest()
                    || previous.ref().reversed() != ref.reversed()) {
                try {
                    updates.replaceIfChanged(MtrTrackGeometry.sampleToEdgeGeometry(id, ref.fromNodeId(),
                            ref.toNodeId(), 1L, ref.railMath(), ref.reversed()));
                } catch (RuntimeException ex) {
                    LOGGER.debug("Skipping invalid MTR rail {} in {}: {}", rail.railHexId(), dim, ex.getMessage());
                    continue;
                }
            }
            EdgeAttributes attrs = MtrTrackGeometry.buildEdgeAttributes(
                    rail.speedLimit1Mps(), rail.speedLimit2Mps(), rail.isPlatform(), rail.isSiding(),
                    rail.canTurnBack(), rail.canAccelerate(), rail.signalColors, ref.reversed());
            if (!attrs.equals(net.edgeAttributes(id))) attributes.put(id, attrs);
            changed.put(id, new SyncedEdge(rail.geometryDigest(), ref));
        }
        updates.applyTo(sink);
        attributes.forEach(sink::setEdgeAttributes);
        synced.keySet().retainAll(desired.keySet());
        synced.putAll(changed);
        hexToEdge.keySet().retainAll(snap.railsByHexId().keySet());
        changed.forEach((id, edge) -> hexToEdge.put(edge.ref().railHexId(), id));
    }

    private static MtrEdgeRef edgeRef(String dim, long id, RailSnapshot rail) {
        boolean reversed = comparePositions(rail.pos1(), rail.pos2()) > 0;
        Position from = reversed ? rail.pos2() : rail.pos1();
        Position to = reversed ? rail.pos1() : rail.pos2();
        return new MtrEdgeRef(dim, id, nodeId(dim, from), nodeId(dim, to), rail.railHexId(),
                from, to, reversed, rail.railMath(), rail.lengthM(),
                reversed ? rail.speedLimit2Mps() : rail.speedLimit1Mps(),
                reversed ? rail.speedLimit1Mps() : rail.speedLimit2Mps(),
                rail.isPlatform(), rail.isSiding(), rail.canTurnBack(), rail.signalColors);
    }

    private static long computeRailGeomDigest(Position p1, Position p2, double len, RailMath math) {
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
        h = mix64(h ^ Double.doubleToLongBits(math.getTiltAngle(0, false)));
        h = mix64(h ^ Double.doubleToLongBits(math.getTiltAngle(len, false)));
        // Include midpoint position + tilt so shape/tilt edits invalidate cleanly.
        var mid = math.getPosition(len * 0.5, false);
        h = mix64(h ^ Double.doubleToLongBits(mid.x()));
        h = mix64(h ^ Double.doubleToLongBits(mid.y()));
        h = mix64(h ^ Double.doubleToLongBits(mid.z()));
        h = mix64(h ^ Double.doubleToLongBits(math.getTiltAngle(len * 0.5, false)));
        return h;
    }

    public static int comparePositions(Position a, Position b) {
        int c = Long.compare(a.getX(), b.getX());
        if (c != 0) return c;
        c = Long.compare(a.getY(), b.getY());
        if (c != 0) return c;
        return Long.compare(a.getZ(), b.getZ());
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
