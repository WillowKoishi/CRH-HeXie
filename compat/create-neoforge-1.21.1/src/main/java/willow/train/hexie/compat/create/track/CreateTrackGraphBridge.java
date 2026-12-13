package willow.train.hexie.compat.create.track;

import com.mojang.logging.LogUtils;
import com.simibubi.create.Create;
import com.simibubi.create.content.trains.GlobalRailwayManager;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.simibubi.create.content.trains.graph.TrackNodeLocation;
import com.simibubi.create.content.trains.track.BezierConnection;
import com.simibubi.create.content.trains.track.TrackMaterial;
import java.util.ArrayList;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.compat.create.railx.RailxCompat;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.track.engine.Direction;
import willow.train.hexie.track.engine.EdgeGeometry;
import willow.train.hexie.track.engine.Id;
import willow.train.hexie.track.engine.RailwayGraph;
import willow.train.hexie.track.engine.RegionKey;
import willow.train.hexie.track.graph.TrackNetwork;
import willow.train.hexie.track.spi.ExternalTrackSink;
import willow.train.hexie.track.spi.PortalLink;

/**
 * Pure SPI bridge synchronizing Create 6.0.10 {@link TrackGraph} topology and geometry into
 * HeXie's per-dimension Z1 {@link TrackNetwork} via {@link ExternalTrackSink}.
 *
 * <p>Uses dedicated high-byte ID namespaces ({@code 0x7C} for Create nodes, {@code 0x7D} for
 * Create edges, {@code 0x7B} for Create inter-dimensional portal links) so IDs are deterministic
 * across reloads and never collide with {@code BlockPos.asLong()} or {@code StraightTrackBridge}'s
 * {@code 0x7E} namespace.</p>
 */
public final class CreateTrackGraphBridge {
    private static final Logger LOGGER = LogUtils.getLogger();

    private static final long TAG_MASK = 0xFF00_0000_0000_0000L;
    private static final long CREATE_NODE_TAG = 0x7C00_0000_0000_0000L;
    private static final long CREATE_EDGE_TAG = 0x7D00_0000_0000_0000L;
    private static final long CREATE_PORTAL_TAG = 0x7B00_0000_0000_0000L;

    private static final long NODE_SEED = 0x9E37_79B9_7F4A_7C15L ^ 0x4352_4541_5445_4E44L;
    private static final long EDGE_SEED = 0x9E37_79B9_7F4A_7C15L ^ 0x4352_4541_5445_4544L;
    private static final long PORTAL_SEED = 0x9E37_79B9_7F4A_7C15L ^ 0x4352_4541_5445_5054L;

    private static final int DIGEST_CHECK_INTERVAL_TICKS = 5;
    private static final double NODE_COORD_QUANTIZE = 1024.0;

    public record CreateEdgeRef(
            TrackGraph graph,
            TrackNode from,
            TrackNode to,
            TrackEdge edge,
            boolean edgeInverted) {}

    public record CreateNodeRef(TrackGraph graph, TrackNode node) {}

    private record EdgeSignature(
            long fromNodeId,
            long toNodeId,
            double p0x, double p0y, double p0z,
            double p1x, double p1y, double p1z,
            double n0x, double n0y, double n0z,
            double n1x, double n1y, double n1z,
            boolean turn,
            double length,
            long bezierHash,
            String materialId,
            boolean edgeInverted) {}

    private record DesiredEdge(
            long edgeId,
            long fromNodeId,
            long toNodeId,
            CreateEdgeRef ref,
            EdgeSignature signature) {}

    private static final class SyncedEdge {
        final long edgeId;
        long primaryChunk;
        Set<Long> chunks;
        EdgeSignature signature;
        long revision;
        volatile CreateEdgeRef ref;

        SyncedEdge(long edgeId, long primaryChunk, Set<Long> chunks, EdgeSignature signature,
                   long revision, CreateEdgeRef ref) {
            this.edgeId = edgeId;
            this.primaryChunk = primaryChunk;
            this.chunks = chunks;
            this.signature = signature;
            this.revision = revision;
            this.ref = ref;
        }
    }

    private static final AtomicBoolean REGISTERED = new AtomicBoolean(false);
    private static final Map<String, Map<Long, SyncedEdge>> SYNCED_EDGES_BY_DIM = new ConcurrentHashMap<>();
    private static final Map<String, Map<Long, CreateNodeRef>> NODES_BY_DIM = new ConcurrentHashMap<>();
    private static final Map<String, Map<Long, PortalLink>> PORTALS_BY_DIM = new ConcurrentHashMap<>();
    private static final Set<String> INITIALIZED_DIMS = ConcurrentHashMap.newKeySet();

    private static int tickCounter = 0;
    private static int lastObservedRailwaysVersion = Integer.MIN_VALUE;
    private static long lastGraphDigest = Long.MIN_VALUE;
    private static volatile long syncGeneration = 0L;

    public static long syncGeneration() {
        return syncGeneration;
    }

    private CreateTrackGraphBridge() {}

    /** Registers NeoForge server lifecycle and tick hooks (idempotent). */
    public static void register() {
        if (!REGISTERED.compareAndSet(false, true)) {
            return;
        }
        NeoForge.EVENT_BUS.addListener(CreateTrackGraphBridge::onServerStarted);
        NeoForge.EVENT_BUS.addListener(CreateTrackGraphBridge::onServerStopping);
        NeoForge.EVENT_BUS.addListener(CreateTrackGraphBridge::onServerTickPost);
    }

    public static boolean isCreateEdge(long hexieEdgeId) {
        return (hexieEdgeId & TAG_MASK) == CREATE_EDGE_TAG;
    }

    public static boolean isCreateNode(long hexieNodeId) {
        return (hexieNodeId & TAG_MASK) == CREATE_NODE_TAG;
    }

    public static String normalizeDimension(String dimensionId) {
        return (dimensionId == null || dimensionId.isBlank()) ? "minecraft:overworld" : dimensionId;
    }

    /**
     * Deterministic 64-bit node ID tagged with {@code 0x7C}.
     * Uses exact {@link TrackNodeLocation#getLocation()} quantized to 1/1024 block so RailX's
     * 1/128-precision {@code TrackNodeLocationDelta} nodes never collide within the same half-block.
     */
    public static long nodeId(TrackNodeLocation loc) {
        Objects.requireNonNull(loc, "loc");
        String dim = dimensionIdOf(loc);
        long qx = quantizeCoordX(loc);
        long qy = quantizeCoordY(loc);
        long qz = quantizeCoordZ(loc);
        long h = NODE_SEED;
        h = mixString(h, dim);
        h = mix64(h ^ qx);
        h = mix64(h ^ qy);
        h = mix64(h ^ qz);
        return CREATE_NODE_TAG | (h & ~TAG_MASK);
    }

    /** Use the same node order as syncAllDimensions, including primary curves stored backwards. */
    public static DirectedEdge directedEdge(String dimensionId, TrackNodeLocation from, TrackNodeLocation to) {
        return new DirectedEdge(edgeId(dimensionId, from, to),
                compareLocations(from, to) <= 0 ? Direction.FORWARD : Direction.BACKWARD);
    }

    /** Deterministic canonical 64-bit undirected edge ID tagged with {@code 0x7D}. */
    public static long edgeId(String dimensionId, TrackNodeLocation a, TrackNodeLocation b) {
        Objects.requireNonNull(a, "a");
        Objects.requireNonNull(b, "b");
        long idA = nodeId(a);
        long idB = nodeId(b);
        long low;
        long high;
        if (compareLocations(a, b) <= 0) {
            low = idA;
            high = idB;
        } else {
            low = idB;
            high = idA;
        }
        long h = EDGE_SEED;
        h = mixString(h, normalizeDimension(dimensionId));
        h = mix64(h ^ low);
        h = mix64(h ^ high);
        return CREATE_EDGE_TAG | (h & ~TAG_MASK);
    }

    /** Thread-safe lookup of the live Create {@link TrackEdge} reference for a synced HeXie edge ID. */
    public static Optional<CreateEdgeRef> lookupEdge(String dimensionId, long hexieEdgeId) {
        if (!isCreateEdge(hexieEdgeId)) {
            return Optional.empty();
        }
        Map<Long, SyncedEdge> map = SYNCED_EDGES_BY_DIM.get(normalizeDimension(dimensionId));
        if (map == null) {
            return Optional.empty();
        }
        SyncedEdge synced = map.get(hexieEdgeId);
        return synced == null ? Optional.empty() : Optional.ofNullable(synced.ref);
    }

    /** Thread-safe reverse lookup from a Create node pair to its synced HeXie edge ID. */
    public static Optional<Long> lookupHexieEdgeId(String dimensionId, TrackNode a, TrackNode b) {
        if (a == null || b == null) {
            return Optional.empty();
        }
        String dim = normalizeDimension(dimensionId);
        long id = edgeId(dim, a.getLocation(), b.getLocation());
        Map<Long, SyncedEdge> map = SYNCED_EDGES_BY_DIM.get(dim);
        if (map == null || !map.containsKey(id)) {
            return Optional.empty();
        }
        return Optional.of(id);
    }

    /** Thread-safe lookup of the live Create {@link TrackNode} reference for a synced HeXie node ID. */
    public static Optional<CreateNodeRef> lookupNode(String dimensionId, long hexieNodeId) {
        if (!isCreateNode(hexieNodeId)) {
            return Optional.empty();
        }
        Map<Long, CreateNodeRef> map = NODES_BY_DIM.get(normalizeDimension(dimensionId));
        return map == null ? Optional.empty() : Optional.ofNullable(map.get(hexieNodeId));
    }

    private static void onServerStarted(ServerStartedEvent event) {
        clearState();
        GlobalRailwayManager railways = Create.RAILWAYS;
        if (railways != null && railways.trackNetworks != null) {
            lastObservedRailwaysVersion = railways.version;
            lastGraphDigest = computeGraphDigest(railways);
        }
        syncAllDimensions(event.getServer(), true);
        syncGeneration++;
    }

    private static void onServerStopping(ServerStoppingEvent event) {
        clearState();
    }

    private static void onServerTickPost(ServerTickEvent.Post event) {
        GlobalRailwayManager railways = Create.RAILWAYS;
        if (railways == null || railways.trackNetworks == null) {
            return;
        }
        tickCounter++;
        int currentVersion = railways.version;
        boolean versionChanged = (currentVersion != lastObservedRailwaysVersion);
        if (!versionChanged && lastGraphDigest != Long.MIN_VALUE && (tickCounter % DIGEST_CHECK_INTERVAL_TICKS) != 0) {
            return;
        }
        long currentDigest = computeGraphDigest(railways);
        boolean changed = versionChanged || (currentDigest != lastGraphDigest);
        if (!changed) {
            return;
        }
        lastObservedRailwaysVersion = currentVersion;
        lastGraphDigest = currentDigest;
        syncAllDimensions(event.getServer(), false);
        syncGeneration++;
    }

    private static void clearState() {
        SYNCED_EDGES_BY_DIM.clear();
        NODES_BY_DIM.clear();
        PORTALS_BY_DIM.clear();
        INITIALIZED_DIMS.clear();
        tickCounter = 0;
        lastObservedRailwaysVersion = Integer.MIN_VALUE;
        lastGraphDigest = Long.MIN_VALUE;
        syncGeneration = 0L;
    }

    private static long computeGraphDigest(GlobalRailwayManager railways) {
        long digest = 0x1000_0000_01B3L;
        int graphCount = 0;
        for (TrackGraph graph : railways.trackNetworks.values()) {
            if (graph == null) {
                continue;
            }
            graphCount++;
            long gHash = graph.id.getMostSignificantBits() ^ graph.id.getLeastSignificantBits();
            gHash = mix64(gHash ^ Integer.toUnsignedLong(graph.getChecksum()));
            // TrackGraph.getChecksum() only sums node netIds and omits edge/Bezier edits;
            // mix directed connection count + turn count so edge-only edits are never missed.
            int nodeCount = 0;
            int connCount = 0;
            int turnCount = 0;
            long nodePosHash = 0L;
            long edgeGeomHash = 0L;
            for (TrackNodeLocation loc : graph.getNodes()) {
                TrackNode n = graph.locateNode(loc);
                if (n == null) continue;
                nodeCount++;
                long nHash = nodeId(loc);
                Vec3 norm = n.getNormal();
                if (norm != null) {
                    nHash = mixVec(nHash, norm);
                }
                nodePosHash += nHash;
                Map<TrackNode, TrackEdge> conns = graph.getConnectionsFrom(n);
                if (conns != null && !conns.isEmpty()) {
                    connCount += conns.size();
                    for (TrackEdge e : conns.values()) {
                        if (e != null) {
                            long eh = Double.doubleToLongBits(e.getLength());
                            if (e.isTurn()) {
                                turnCount++;
                                eh = mix64(eh ^ hashBezierConnection(e.getTurn()));
                            }
                            edgeGeomHash += eh;
                        }
                    }
                }
            }
            gHash = mix64(gHash ^ Integer.toUnsignedLong(nodeCount));
            gHash = mix64(gHash ^ (Integer.toUnsignedLong(connCount) << 32) ^ Integer.toUnsignedLong(turnCount));
            gHash = mix64(gHash ^ nodePosHash);
            gHash = mix64(gHash ^ edgeGeomHash);
            // Order-independent accumulation across map iteration order.
            digest += gHash;
        }
        return mix64(digest ^ graphCount);
    }

    private static void syncAllDimensions(MinecraftServer server, boolean forceFull) {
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

        Map<String, Map<Long, DesiredEdge>> desiredEdgesByDim = new HashMap<>();
        Map<String, Map<Long, CreateNodeRef>> desiredNodesByDim = new HashMap<>();
        Map<String, Map<Long, PortalLink>> desiredPortalsByDim = new HashMap<>();
        for (String dim : loadedLevels.keySet()) {
            desiredEdgesByDim.put(dim, new LinkedHashMap<>());
            desiredNodesByDim.put(dim, new HashMap<>());
            desiredPortalsByDim.put(dim, new LinkedHashMap<>());
        }

        Set<Long> seenPortals = new HashSet<>();

        for (TrackGraph graph : railways.trackNetworks.values()) {
            if (graph == null || graph.isEmpty()) {
                continue;
            }
            for (TrackNodeLocation locU : graph.getNodes()) {
                TrackNode u = graph.locateNode(locU);
                if (u == null) {
                    continue;
                }
                String dimU = dimensionIdOf(locU);
                long nodeIdU = nodeId(locU);
                Map<Long, CreateNodeRef> nodeMapU = desiredNodesByDim.get(dimU);
                if (nodeMapU != null) {
                    nodeMapU.put(nodeIdU, new CreateNodeRef(graph, u));
                }

                Map<TrackNode, TrackEdge> conns = graph.getConnectionsFrom(u);
                if (conns == null || conns.isEmpty()) {
                    continue;
                }
                for (Map.Entry<TrackNode, TrackEdge> entry : conns.entrySet()) {
                    TrackNode v = entry.getKey();
                    TrackEdge createEdge = entry.getValue();
                    if (v == null || createEdge == null) {
                        continue;
                    }
                    TrackNodeLocation locV = v.getLocation();
                    String dimV = dimensionIdOf(locV);
                    long nodeIdV = nodeId(locV);

                    if (createEdge.isInterDimensional() || !dimU.equals(dimV)) {
                        collectPortalLink(dimU, nodeIdU, dimV, nodeIdV, seenPortals, desiredPortalsByDim);
                        continue;
                    }
                    if (!loadedLevels.containsKey(dimU)) {
                        continue;
                    }
                    double len = createEdge.getLength();
                    if (!Double.isFinite(len) || len <= 1e-6) {
                        continue;
                    }

                    int cmp = compareLocations(locU, locV);
                    if (cmp == 0) {
                        continue;
                    }
                    Map<TrackNode, TrackEdge> revConns = graph.getConnectionsFrom(v);
                    TrackEdge revEdge = revConns != null ? revConns.get(u) : null;
                    boolean hasReverse = revEdge != null;
                    if (cmp > 0 && hasReverse) {
                        // Canonical direction (locV -> locU) processes this undirected segment.
                        continue;
                    }

                    TrackNode canonFrom = cmp < 0 ? u : v;
                    TrackNode canonTo = cmp < 0 ? v : u;
                    long canonFromId = cmp < 0 ? nodeIdU : nodeIdV;
                    long canonToId = cmp < 0 ? nodeIdV : nodeIdU;
                    boolean inverted = cmp > 0;
                    TrackEdge sampleEdge = createEdge;
                    if (createEdge.isTurn() && !createEdge.getTurn().primary
                            && revEdge != null && revEdge.isTurn() && revEdge.getTurn().primary) {
                        // Always sample the rendered primary BezierConnection (CurveRailModel / TrackRenderer
                        // only render primary curves) so track path geometry matches iron rails 1:1 even on
                        // asymmetric Create Beziers.
                        sampleEdge = revEdge;
                        inverted = !inverted;
                    }
                    long hexieEdgeId = edgeId(dimU, canonFrom.getLocation(), canonTo.getLocation());

                    EdgeSignature sig = computeSignature(
                            graph, canonFromId, canonToId, sampleEdge, inverted);
                    CreateEdgeRef ref = new CreateEdgeRef(graph, canonFrom, canonTo, sampleEdge, inverted);
                    desiredEdgesByDim.get(dimU).put(
                            hexieEdgeId, new DesiredEdge(hexieEdgeId, canonFromId, canonToId, ref, sig));
                }
            }
        }

        for (Map.Entry<String, ServerLevel> levelEntry : loadedLevels.entrySet()) {
            String dim = levelEntry.getKey();
            ServerLevel level = levelEntry.getValue();
            boolean firstForDim = INITIALIZED_DIMS.add(dim) || forceFull;
            reconcileNodes(dim, desiredNodesByDim.get(dim));
            reconcileDimensionEdges(level, dim, desiredEdgesByDim.get(dim), firstForDim);
            reconcileDimensionPortals(level, dim, desiredPortalsByDim.get(dim));
        }
    }

    private static void collectPortalLink(
            String dimU, long nodeIdU,
            String dimV, long nodeIdV,
            Set<Long> seenPortals,
            Map<String, Map<Long, PortalLink>> desiredPortalsByDim) {
        int dimCmp = dimU.compareTo(dimV);
        boolean swap = dimCmp > 0 || (dimCmp == 0 && Long.compare(nodeIdU, nodeIdV) > 0);
        String fromDim = swap ? dimV : dimU;
        long fromNode = swap ? nodeIdV : nodeIdU;
        String toDim = swap ? dimU : dimV;
        long toNode = swap ? nodeIdU : nodeIdV;

        long portalId = packPortalId(fromDim, fromNode, toDim, toNode);
        if (!seenPortals.add(portalId)) {
            return;
        }
        PortalLink link = new PortalLink(portalId, Id.parse(fromDim), fromNode, Id.parse(toDim), toNode, true);
        Map<Long, PortalLink> mapFrom = desiredPortalsByDim.get(fromDim);
        if (mapFrom != null) {
            mapFrom.put(portalId, link);
        }
        Map<Long, PortalLink> mapTo = desiredPortalsByDim.get(toDim);
        if (mapTo != null) {
            mapTo.put(portalId, link);
        }
    }

    private static void reconcileNodes(String dim, Map<Long, CreateNodeRef> desiredNodes) {
        Map<Long, CreateNodeRef> target = NODES_BY_DIM.computeIfAbsent(dim, k -> new ConcurrentHashMap<>());
        target.keySet().removeIf(id -> !desiredNodes.containsKey(id));
        target.putAll(desiredNodes);
    }

    private static void reconcileDimensionEdges(
            ServerLevel level,
            String dim,
            Map<Long, DesiredEdge> desired,
            boolean prunePersistedStale) {
        TrackNetwork net = NeoForgeHexieServerState.trackNetwork(level);
        if (net == null) {
            return;
        }
        ExternalTrackSink sink = NeoForgeHexieServerState.externalTrackSink(level);
        if (sink == null) {
            return;
        }

        Map<Long, SyncedEdge> syncedMap = SYNCED_EDGES_BY_DIM.computeIfAbsent(dim, k -> new ConcurrentHashMap<>());

        // 1. Collect removals (edges tracked in syncedMap, plus stale persisted Create edges on startup).
        Map<Long, Set<Long>> removalsByChunk = new LinkedHashMap<>();
        List<Long> removedEdgeIds = new ArrayList<>();
        for (Map.Entry<Long, SyncedEdge> entry : syncedMap.entrySet()) {
            long edgeId = entry.getKey();
            if (!desired.containsKey(edgeId)) {
                removedEdgeIds.add(edgeId);
                if (net.hasEdge(edgeId)) {
                    Long chunkKey = findOwningChunk(net, edgeId, entry.getValue().primaryChunk, entry.getValue().chunks);
                    if (chunkKey != null) {
                        removalsByChunk.computeIfAbsent(chunkKey, k -> new LinkedHashSet<>()).add(edgeId);
                    }
                }
            }
        }
        if (prunePersistedStale) {
            for (long existingId : net.allEdgeIds()) {
                if (isCreateEdge(existingId) && !desired.containsKey(existingId) && !syncedMap.containsKey(existingId)) {
                    Long chunkKey = findOwningChunk(net, existingId, null, null);
                    if (chunkKey != null) {
                        removalsByChunk.computeIfAbsent(chunkKey, k -> new LinkedHashSet<>()).add(existingId);
                    }
                }
            }
        }
        for (Map.Entry<Long, Set<Long>> rem : removalsByChunk.entrySet()) {
            sink.editChunk(rem.getKey(), List.of(), rem.getValue(), Map.of());
        }
        for (long id : removedEdgeIds) {
            syncedMap.remove(id);
        }

        // 2. Collect additions & updates grouped by primary chunk.
        Map<Long, List<RailwayGraph.TrackEdge>> replacementsByChunk = new LinkedHashMap<>();
        for (DesiredEdge want : desired.values()) {
            long edgeId = want.edgeId();
            SyncedEdge existing = syncedMap.get(edgeId);
            if (existing != null && existing.signature.equals(want.signature()) && net.hasEdge(edgeId)) {
                // Keep live Create graph/node/edge references fresh across splits/merges without rebuilding geometry.
                existing.ref = want.ref();
                continue;
            }

            EdgeGeometry sampled;
            try {
                long nextRev = net.hasEdge(edgeId)
                        ? net.graph().geometry(edgeId).geometryRevision() + 1L
                        : 1L;
                sampled = sampleCanonicalEdge(want, nextRev);
            } catch (RuntimeException ex) {
                LOGGER.debug("Skipping non-sampleable Create edge {} in {}: {}", edgeId, dim, ex.getMessage());
                continue;
            }

            Set<Long> chunks = collectEdgeChunks(sampled.samples());
            long primaryChunk = chunks.iterator().next();

            // On startup after TrackNetworkSavedData restore, adopt matching geometry with zero churn.
            if (existing == null && net.hasEdge(edgeId)) {
                EdgeGeometry restored = net.graph().geometry(edgeId);
                if (sameGeometry(restored, sampled)) {
                    Long owning = findOwningChunk(net, edgeId, primaryChunk, chunks);
                    syncedMap.put(edgeId, new SyncedEdge(
                            edgeId, owning != null ? owning : primaryChunk, chunks, want.signature(),
                            restored.geometryRevision(), want.ref()));
                    continue;
                }
            }

            replacementsByChunk.computeIfAbsent(primaryChunk, k -> new ArrayList<>())
                    .add(new RailwayGraph.TrackEdge(sampled, chunks));
            syncedMap.put(edgeId, new SyncedEdge(
                    edgeId, primaryChunk, chunks, want.signature(), sampled.geometryRevision(), want.ref()));
        }

        for (Map.Entry<Long, List<RailwayGraph.TrackEdge>> add : replacementsByChunk.entrySet()) {
            sink.editChunk(add.getKey(), add.getValue(), Set.of(), Map.of());
        }
    }

    private static void reconcileDimensionPortals(
            ServerLevel level, String dim, Map<Long, PortalLink> desiredPortals) {
        ExternalTrackSink sink = NeoForgeHexieServerState.externalTrackSink(level);
        if (sink == null) {
            return;
        }
        Map<Long, PortalLink> syncedPortals = PORTALS_BY_DIM.computeIfAbsent(dim, k -> new ConcurrentHashMap<>());
        List<Long> toRemove = new ArrayList<>();
        for (long existingId : syncedPortals.keySet()) {
            if (!desiredPortals.containsKey(existingId)) {
                toRemove.add(existingId);
            }
        }
        for (long id : toRemove) {
            syncedPortals.remove(id);
            sink.removePortalLink(id);
        }
        for (Map.Entry<Long, PortalLink> entry : desiredPortals.entrySet()) {
            PortalLink prev = syncedPortals.get(entry.getKey());
            if (!entry.getValue().equals(prev)) {
                syncedPortals.put(entry.getKey(), entry.getValue());
                sink.addPortalLink(entry.getValue());
            }
        }
    }

    private static EdgeGeometry sampleCanonicalEdge(DesiredEdge want, long revision) {
        CreateEdgeRef ref = want.ref();
        TrackGraph samplingGraph = RailxCompat.connected(Create.RAILWAYS, ref.graph());
        EdgeGeometry geom = CreateTrackGeometry.sampleToEdgeGeometry(
                want.edgeId(), want.fromNodeId(), want.toNodeId(), revision, samplingGraph, ref.edge());
        if (!ref.edgeInverted()) {
            return geom;
        }
        List<Point3> revPoints = new ArrayList<>(geom.samples());
        Collections.reverse(revPoints);
        List<Float> revRolls = List.of();
        if (geom.hasCant()) {
            List<Float> rolls = new ArrayList<>(geom.rollRad().size());
            for (int i = geom.rollRad().size() - 1; i >= 0; i--) {
                rolls.add(-geom.rollRad().get(i));
            }
            revRolls = rolls;
        }
        return new EdgeGeometry(want.edgeId(), want.fromNodeId(), want.toNodeId(), revision, revPoints, revRolls);
    }

    private static EdgeSignature computeSignature(
            TrackGraph graph, long fromNodeId, long toNodeId, TrackEdge edge, boolean edgeInverted) {
        TrackGraph endpointGraph = (!edge.isTurn() && RailxCompat.isLoaded())
                ? RailxCompat.connected(Create.RAILWAYS, graph)
                : graph;
        Vec3 p0 = edge.isTurn() ? edge.getPosition(graph, 0.0)
                : RailxCompat.straightEndpoint(endpointGraph, edge, true);
        Vec3 p1 = edge.isTurn() ? edge.getPosition(graph, 1.0)
                : RailxCompat.straightEndpoint(endpointGraph, edge, false);
        Vec3 n0 = edge.node1.getNormal();
        Vec3 n1 = edge.node2.getNormal();
        if (n0 == null) {
            n0 = new Vec3(0.0, 1.0, 0.0);
        }
        if (n1 == null) {
            n1 = new Vec3(0.0, 1.0, 0.0);
        }
        long bezierHash = 0L;
        if (edge.isTurn()) {
            bezierHash = hashBezierConnection(edge.getTurn());
        } else {
            // Straight edges snap endpoints to adjacent curve joints (CreateTrackGeometry.findAdjacentCurveJoint).
            // Include adjacent curve hashes so adding/removing/modifying a neighboring curve refreshes the straight edge!
            long adjHash = 0L;
            adjHash ^= hashAdjacentCurves(endpointGraph, edge.node1, edge);
            adjHash ^= Long.rotateLeft(hashAdjacentCurves(endpointGraph, edge.node2, edge), 17);
            bezierHash = adjHash;
        }
        TrackMaterial mat = edge.getTrackMaterial();
        String matId = (mat != null && mat.id != null) ? mat.id.toString() : "";
        return new EdgeSignature(
                fromNodeId, toNodeId,
                p0.x, p0.y, p0.z,
                p1.x, p1.y, p1.z,
                n0.x, n0.y, n0.z,
                n1.x, n1.y, n1.z,
                edge.isTurn(),
                edge.getLength(),
                bezierHash,
                matId,
                edgeInverted);
    }

    private static long hashBezierConnection(BezierConnection c) {
        if (c == null) return 0L;
        long h = 0x517C_C1B7_2722_0A95L;
        h = mixVec(h, c.starts.getFirst());
        h = mixVec(h, c.starts.getSecond());
        h = mixVec(h, c.axes.getFirst());
        h = mixVec(h, c.axes.getSecond());
        h = mixVec(h, c.normals.getFirst());
        h = mixVec(h, c.normals.getSecond());
        h = mix64(h ^ Double.doubleToLongBits(c.getHandleLength()));
        if (c.smoothing != null) {
            h = mix64(h ^ Integer.toUnsignedLong(c.smoothing.getFirst()));
            h = mix64(h ^ Integer.toUnsignedLong(c.smoothing.getSecond()));
        }
        return h;
    }

    private static long hashAdjacentCurves(TrackGraph graph, TrackNode node, TrackEdge self) {
        if (graph == null || node == null) return 0L;
        TrackNode resolved = graph.locateNode(node.getLocation());
        if (resolved == null) resolved = node;
        Map<TrackNode, TrackEdge> conns = graph.getConnectionsFrom(resolved);
        if (conns == null || conns.isEmpty()) return 0L;
        long acc = 0L;
        for (TrackEdge other : conns.values()) {
            if (other == null || other == self || !other.isTurn()) continue;
            long h = hashBezierConnection(other.getTurn());
            TrackMaterial om = other.getTrackMaterial();
            if (om != null && om.id != null) {
                h = mix64(h ^ om.id.toString().hashCode());
            }
            // Order-independent accumulation across connection map order.
            acc += h;
        }
        return acc;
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
        if (cx0 == cx1 && cz0 == cz1) {
            return;
        }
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

    private static String dimensionIdOf(TrackNodeLocation loc) {
        ResourceKey<Level> key = loc.getDimension();
        return key != null ? key.location().toString() : "minecraft:overworld";
    }

    private static long quantizeCoordX(TrackNodeLocation loc) {
        Vec3 pos = loc.getLocation();
        return pos != null ? Math.round(pos.x * NODE_COORD_QUANTIZE) : (long) loc.getX() * 512L;
    }

    private static long quantizeCoordY(TrackNodeLocation loc) {
        Vec3 pos = loc.getLocation();
        return pos != null
                ? Math.round(pos.y * NODE_COORD_QUANTIZE)
                : (long) loc.getY() * 512L + (long) loc.yOffsetPixels * 64L;
    }

    private static long quantizeCoordZ(TrackNodeLocation loc) {
        Vec3 pos = loc.getLocation();
        return pos != null ? Math.round(pos.z * NODE_COORD_QUANTIZE) : (long) loc.getZ() * 512L;
    }

    private static int compareLocations(TrackNodeLocation a, TrackNodeLocation b) {
        int c = Long.compare(quantizeCoordX(a), quantizeCoordX(b));
        if (c != 0) return c;
        c = Long.compare(quantizeCoordY(a), quantizeCoordY(b));
        if (c != 0) return c;
        c = Long.compare(quantizeCoordZ(a), quantizeCoordZ(b));
        if (c != 0) return c;
        c = Integer.compare(a.getX(), b.getX());
        if (c != 0) return c;
        c = Integer.compare(a.getY(), b.getY());
        if (c != 0) return c;
        c = Integer.compare(a.getZ(), b.getZ());
        if (c != 0) return c;
        return Integer.compare(a.yOffsetPixels, b.yOffsetPixels);
    }

    private static long packPortalId(String fromDim, long fromNode, String toDim, long toNode) {
        long h = PORTAL_SEED;
        h = mixString(h, fromDim);
        h = mix64(h ^ fromNode);
        h = mixString(h, toDim);
        h = mix64(h ^ toNode);
        return CREATE_PORTAL_TAG | (h & ~TAG_MASK);
    }

    private static long mixVec(long h, Vec3 v) {
        if (v == null) {
            return mix64(h);
        }
        h = mix64(h ^ Double.doubleToLongBits(v.x));
        h = mix64(h ^ Double.doubleToLongBits(v.y));
        return mix64(h ^ Double.doubleToLongBits(v.z));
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
