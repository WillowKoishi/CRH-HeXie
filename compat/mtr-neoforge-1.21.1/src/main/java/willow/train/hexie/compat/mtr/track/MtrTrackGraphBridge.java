package willow.train.hexie.compat.mtr.track;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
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
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.compat.mtr.mixin.RailSignalAccessor;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.track.engine.EdgeGeometry;
import willow.train.hexie.track.engine.RailwayGraph;
import willow.train.hexie.track.engine.RegionKey;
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
            long geometryDigest) {}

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
        public double speedLimitMps(boolean forward) {
            return forward ? speedLimitFwdMps : speedLimitBwdMps;
        }
    }

    private record EdgeSignature(
            long fromNodeId,
            long toNodeId,
            long geometryDigest,
            double speedLimitFwdMps,
            double speedLimitBwdMps,
            boolean isPlatform,
            boolean isSiding,
            boolean canTurnBack,
            boolean canAccelerate,
            int signalColorsHash,
            boolean reversed) {}

    private static final class SyncedEdge {
        final long edgeId;
        long primaryChunk;
        Set<Long> chunks;
        EdgeSignature signature;
        long revision;
        volatile MtrEdgeRef ref;

        SyncedEdge(long edgeId, long primaryChunk, Set<Long> chunks, EdgeSignature signature,
                   long revision, MtrEdgeRef ref) {
            this.edgeId = edgeId;
            this.primaryChunk = primaryChunk;
            this.chunks = chunks;
            this.signature = signature;
            this.revision = revision;
            this.ref = ref;
        }
    }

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

            long geomDigest = computeRailGeomDigest(p1, p2, len, math, v1, v2,
                    rail.isPlatform(), rail.isSiding(), rail.canTurnBack(), rail.canAccelerate(), signalColors);
            railDigest += mix64(geomDigest ^ hexId.hashCode());

            railsByHexId.put(hexId, new RailSnapshot(
                    hexId, p1, p2, math, len, v1, v2,
                    rail.isPlatform(), rail.isSiding(), rail.canTurnBack(), rail.canAccelerate(),
                    signalColors, blockedMap, geomDigest));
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

        Map<String, RailSnapshot> immutableRails = Map.copyOf(railsByHexId);
        Map<Long, StationSnapshot> immutableStations = Map.copyOf(stationsById);
        Map<Long, PlatformSnapshot> immutablePlatforms = Map.copyOf(platformsById);
        Map<Long, RouteSnapshot> immutableRoutes = Map.copyOf(routesById);

        SimulatorSnapshot prev = LATEST_SNAPSHOTS_BY_DIM.get(mcDim);
        if (prev != null
                && prev.railTopologyDigest() == railDigest
                && prev.railsByHexId().equals(immutableRails)
                && prev.stationsById().equals(immutableStations)
                && prev.platformsById().equals(immutablePlatforms)
                && prev.routesById().equals(immutableRoutes)) {
            return prev;
        }

        return new SimulatorSnapshot(
                mcDim,
                SNAPSHOT_SEQ.incrementAndGet(),
                sim.getCurrentMillis(),
                railDigest,
                immutableRails,
                immutableStations,
                immutablePlatforms,
                immutableRoutes);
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
        return Map.copyOf(out);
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

    private static void applyPendingSnapshots(MinecraftServer server) {
        if (LATEST_SNAPSHOTS_BY_DIM.isEmpty()) return;
        boolean anyPending = false;
        for (var entry : LATEST_SNAPSHOTS_BY_DIM.entrySet()) {
            SimulatorSnapshot snap = entry.getValue();
            if (snap == null) continue;
            Long prevDigest = APPLIED_RAIL_DIGEST_BY_DIM.get(entry.getKey());
            if (prevDigest == null || prevDigest != snap.railTopologyDigest()) {
                anyPending = true;
                break;
            }
        }
        if (!anyPending) return;
        Map<String, ServerLevel> loadedLevels = new LinkedHashMap<>();
        for (ServerLevel level : server.getAllLevels()) {
            loadedLevels.put(level.dimension().location().toString(), level);
        }
        for (var entry : LATEST_SNAPSHOTS_BY_DIM.entrySet()) {
            String dim = entry.getKey();
            SimulatorSnapshot snap = entry.getValue();
            ServerLevel level = loadedLevels.get(dim);
            if (level == null || snap == null) continue;
            Long prevDigest = APPLIED_RAIL_DIGEST_BY_DIM.get(dim);
            if (prevDigest != null && prevDigest == snap.railTopologyDigest()) {
                continue;
            }
            reconcileDimensionRails(level, dim, snap);
            APPLIED_RAIL_DIGEST_BY_DIM.put(dim, snap.railTopologyDigest());
            syncGeneration++;
        }
    }

    private static void reconcileDimensionRails(ServerLevel level, String dim, SimulatorSnapshot snap) {
        TrackNetwork net = NeoForgeHexieServerState.trackNetwork(dim);
        ExternalTrackSink sink = NeoForgeHexieServerState.externalTrackSink(level);
        if (net == null || sink == null) return;

        Map<Long, SyncedEdge> synced = SYNCED_EDGES_BY_DIM.computeIfAbsent(dim, k -> new ConcurrentHashMap<>());
        Map<String, Long> hexToEdge = RAIL_HEX_TO_EDGE_ID_BY_DIM.computeIfAbsent(dim, k -> new ConcurrentHashMap<>());

        // Build canonical desired edges keyed by deterministic 0x7A edgeId.
        Map<Long, DesiredRail> desired = new LinkedHashMap<>(snap.railsByHexId().size());
        for (RailSnapshot rs : snap.railsByHexId().values()) {
            boolean reversed = comparePositions(rs.pos1(), rs.pos2()) > 0;
            Position fromPos = reversed ? rs.pos2() : rs.pos1();
            Position toPos = reversed ? rs.pos1() : rs.pos2();
            long fromNodeId = nodeId(dim, fromPos);
            long toNodeId = nodeId(dim, toPos);
            long edgeId = edgeId(dim, fromPos, toPos);

            double speedFwd = reversed ? rs.speedLimit2Mps() : rs.speedLimit1Mps();
            double speedBwd = reversed ? rs.speedLimit1Mps() : rs.speedLimit2Mps();
            MtrEdgeRef ref = new MtrEdgeRef(
                    dim, edgeId, fromNodeId, toNodeId, rs.railHexId(),
                    fromPos, toPos, reversed, rs.railMath(), rs.lengthM(),
                    speedFwd, speedBwd, rs.isPlatform(), rs.isSiding(), rs.canTurnBack(),
                    rs.signalColors());
            EdgeSignature sig = new EdgeSignature(
                    fromNodeId, toNodeId, rs.geometryDigest(),
                    speedFwd, speedBwd, rs.isPlatform(), rs.isSiding(), rs.canTurnBack(),
                    rs.canAccelerate(), Arrays.hashCode(rs.signalColors()), reversed);
            desired.put(edgeId, new DesiredRail(rs, ref, sig));
        }

        // First reconciliation after server start: clean up persisted stale MTR edges no longer in TSC.
        boolean firstPass = INITIALIZED_DIMS.add(dim);
        if (firstPass) {
            Set<Long> persistedStale = new HashSet<>();
            for (long existingId : net.graph().allEdgeIds()) {
                if (isMtrEdge(existingId) && !desired.containsKey(existingId)) {
                    persistedStale.add(existingId);
                }
            }
            if (!persistedStale.isEmpty()) {
                Map<Long, Set<Long>> staleByChunk = new LinkedHashMap<>();
                for (long staleId : persistedStale) {
                    Long chunk = findOwningChunk(net, staleId, null, null);
                    if (chunk != null) {
                        staleByChunk.computeIfAbsent(chunk, k -> new LinkedHashSet<>()).add(staleId);
                    }
                }
                for (var rem : staleByChunk.entrySet()) {
                    sink.editChunk(rem.getKey(), List.of(), rem.getValue(), Map.of());
                }
            }
        }

        Map<Long, Set<Long>> removalsByChunk = new LinkedHashMap<>();
        Map<Long, List<RailwayGraph.TrackEdge>> replacementsByChunk = new LinkedHashMap<>();
        Map<Long, EdgeAttributes> updatedAttributes = new LinkedHashMap<>();

        // Detect removed MTR edges.
        List<Long> removedIds = new ArrayList<>();
        for (var entry : synced.entrySet()) {
            long edgeId = entry.getKey();
            if (!desired.containsKey(edgeId)) {
                removedIds.add(edgeId);
                SyncedEdge old = entry.getValue();
                Long chunk = findOwningChunk(net, edgeId, old.primaryChunk, old.chunks);
                if (chunk != null) {
                    removalsByChunk.computeIfAbsent(chunk, k -> new LinkedHashSet<>()).add(edgeId);
                }
            }
        }
        for (long id : removedIds) {
            SyncedEdge removed = synced.remove(id);
            if (removed != null && removed.ref != null) {
                hexToEdge.remove(removed.ref.railHexId());
            }
        }

        // Detect new or changed MTR edges.
        for (var entry : desired.entrySet()) {
            long edgeId = entry.getKey();
            DesiredRail want = entry.getValue();
            SyncedEdge existing = synced.get(edgeId);
            boolean presentInGraph = net.graph().findGeometry(edgeId).isPresent();
            if (existing != null && presentInGraph && existing.signature.equals(want.signature())) {
                existing.ref = want.ref();
                hexToEdge.put(want.ref().railHexId(), edgeId);
                continue;
            }

            long nextRev = existing != null ? existing.revision + 1L : 1L;
            EdgeGeometry geom;
            try {
                geom = MtrTrackGeometry.sampleToEdgeGeometry(
                        edgeId,
                        want.ref().fromNodeId(),
                        want.ref().toNodeId(),
                        nextRev,
                        want.ref().railMath(),
                        want.ref().reversed());
            } catch (RuntimeException ex) {
                LOGGER.debug("Skipping invalid MTR rail {} in {}: {}", want.ref().railHexId(), dim, ex.getMessage());
                continue;
            }

            EdgeAttributes attrs = MtrTrackGeometry.buildEdgeAttributes(
                    want.rail().speedLimit1Mps(),
                    want.rail().speedLimit2Mps(),
                    want.rail().isPlatform(),
                    want.rail().isSiding(),
                    want.rail().canTurnBack(),
                    want.rail().canAccelerate(),
                    want.rail().signalColors(),
                    want.ref().reversed());

            Set<Long> chunks = collectEdgeChunks(geom.samples());
            long primaryChunk = chunks.iterator().next();

            // If geometry already matches persisted TrackNetworkSavedData, adopt without rewriting chunk.
            Optional<EdgeGeometry> existingGeomOpt = net.graph().findGeometry(edgeId);
            if (existing == null && existingGeomOpt.isPresent() && sameGeometry(existingGeomOpt.get(), geom)) {
                SyncedEdge adopted = new SyncedEdge(
                        edgeId, primaryChunk, chunks, want.signature(), existingGeomOpt.get().geometryRevision(), want.ref());
                synced.put(edgeId, adopted);
                hexToEdge.put(want.ref().railHexId(), edgeId);
                updatedAttributes.put(edgeId, attrs);
                continue;
            }

            if (presentInGraph) {
                Long oldChunk = findOwningChunk(
                        net,
                        edgeId,
                        existing != null ? existing.primaryChunk : null,
                        existing != null ? existing.chunks : chunks);
                if (oldChunk != null) {
                    removalsByChunk.computeIfAbsent(oldChunk, k -> new LinkedHashSet<>()).add(edgeId);
                }
            }

            RailwayGraph.TrackEdge trackEdge = new RailwayGraph.TrackEdge(geom, chunks);
            replacementsByChunk.computeIfAbsent(primaryChunk, k -> new ArrayList<>()).add(trackEdge);
            synced.put(edgeId, new SyncedEdge(edgeId, primaryChunk, chunks, want.signature(), nextRev, want.ref()));
            hexToEdge.put(want.ref().railHexId(), edgeId);
            updatedAttributes.put(edgeId, attrs);
        }

        for (var rem : removalsByChunk.entrySet()) {
            sink.editChunk(rem.getKey(), List.of(), rem.getValue(), Map.of());
        }
        for (var add : replacementsByChunk.entrySet()) {
            sink.editChunk(add.getKey(), add.getValue(), Set.of(), Map.of());
        }
        for (var attr : updatedAttributes.entrySet()) {
            sink.setEdgeAttributes(attr.getKey(), attr.getValue());
        }
    }

    private record DesiredRail(RailSnapshot rail, MtrEdgeRef ref, EdgeSignature signature) {}

    private static long computeRailGeomDigest(
            Position p1, Position p2, double len, RailMath math,
            double v1, double v2, boolean isPlatform, boolean isSiding,
            boolean canTurnBack, boolean canAccelerate, int[] signalColors) {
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
        h = mix64(h ^ Double.doubleToLongBits(v1));
        h = mix64(h ^ Double.doubleToLongBits(v2));
        long flags = (isPlatform ? 1L : 0L)
                | (isSiding ? 2L : 0L)
                | (canTurnBack ? 4L : 0L)
                | (canAccelerate ? 8L : 0L);
        h = mix64(h ^ flags);
        h = mix64(h ^ Arrays.hashCode(signalColors));
        // Include midpoint position + tilt so shape/tilt edits invalidate cleanly.
        var mid = math.getPosition(len * 0.5, false);
        h = mix64(h ^ Double.doubleToLongBits(mid.x()));
        h = mix64(h ^ Double.doubleToLongBits(mid.y()));
        h = mix64(h ^ Double.doubleToLongBits(mid.z()));
        h = mix64(h ^ Double.doubleToLongBits(math.getTiltAngle(len * 0.5, false)));
        return h;
    }

    private static Long findOwningChunk(TrackNetwork net, long edgeId, Long hintPrimary, Set<Long> hintChunks) {
        if (hintPrimary != null && net.graph().edgesInChunk(hintPrimary).contains(edgeId)) {
            return hintPrimary;
        }
        if (hintChunks != null) {
            for (long c : hintChunks) {
                if (net.graph().edgesInChunk(c).contains(edgeId)) {
                    return c;
                }
            }
        }
        Optional<EdgeGeometry> geomOpt = net.graph().findGeometry(edgeId);
        if (geomOpt.isPresent()) {
            for (long c : collectEdgeChunks(geomOpt.get().samples())) {
                if (net.graph().edgesInChunk(c).contains(edgeId)) {
                    return c;
                }
            }
        }
        return null;
    }

    private static Set<Long> collectEdgeChunks(List<Point3> samples) {
        Set<Long> chunks = new LinkedHashSet<>();
        for (int i = 0; i < samples.size(); i++) {
            Point3 p = samples.get(i);
            chunks.add(RegionKey.chunkKey((int) Math.floor(p.x() / 16.0), (int) Math.floor(p.z() / 16.0)));
            if (i > 0) {
                collectSegmentChunks(samples.get(i - 1), p, chunks);
            }
        }
        return chunks;
    }

    private static void collectSegmentChunks(Point3 a, Point3 b, Set<Long> out) {
        int cx0 = (int) Math.floor(a.x() / 16.0);
        int cz0 = (int) Math.floor(a.z() / 16.0);
        int cx1 = (int) Math.floor(b.x() / 16.0);
        int cz1 = (int) Math.floor(b.z() / 16.0);
        out.add(RegionKey.chunkKey(cx0, cz0));
        if (cx0 == cx1 && cz0 == cz1) return;
        double dx = b.x() - a.x();
        double dz = b.z() - a.z();
        double dist = Math.hypot(dx, dz);
        int steps = Math.max(1, (int) Math.ceil(dist / 4.0));
        for (int s = 1; s < steps; s++) {
            double f = (double) s / steps;
            int cx = (int) Math.floor((a.x() + dx * f) / 16.0);
            int cz = (int) Math.floor((a.z() + dz * f) / 16.0);
            out.add(RegionKey.chunkKey(cx, cz));
        }
        out.add(RegionKey.chunkKey(cx1, cz1));
    }

    private static boolean sameGeometry(EdgeGeometry a, EdgeGeometry b) {
        return a.fromNode() == b.fromNode()
                && a.toNode() == b.toNode()
                && a.samples().equals(b.samples())
                && a.rollRad().equals(b.rollRad());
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
