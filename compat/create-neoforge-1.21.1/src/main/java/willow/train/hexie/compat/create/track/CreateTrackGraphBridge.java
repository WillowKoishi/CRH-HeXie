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
import java.util.LinkedHashMap;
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
import willow.train.hexie.track.graph.TrackEdgeUpdates;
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

    private static final AtomicBoolean REGISTERED = new AtomicBoolean(false);
    private static final Map<String, Map<Long, DesiredEdge>> SYNCED_EDGES_BY_DIM = new ConcurrentHashMap<>();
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
        return nodeId(dimensionIdOf(loc), loc);
    }

    private static long nodeId(String dimension, TrackNodeLocation loc) {
        Vec3 pos = loc.getLocation();
        long h = mixString(NODE_SEED, dimension);
        h = mix64(h ^ quantizeCoordX(loc, pos));
        h = mix64(h ^ quantizeCoordY(loc, pos));
        h = mix64(h ^ quantizeCoordZ(loc, pos));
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
        return compareLocations(a, b) <= 0
                ? canonicalEdgeId(dimensionId, idA, idB)
                : canonicalEdgeId(dimensionId, idB, idA);
    }

    private static long canonicalEdgeId(String dimensionId, long low, long high) {
        long h = mixString(EDGE_SEED, normalizeDimension(dimensionId));
        h = mix64(h ^ low);
        h = mix64(h ^ high);
        return CREATE_EDGE_TAG | (h & ~TAG_MASK);
    }

    /** Thread-safe lookup of the live Create {@link TrackEdge} reference for a synced HeXie edge ID. */
    public static Optional<CreateEdgeRef> lookupEdge(String dimensionId, long hexieEdgeId) {
        if (!isCreateEdge(hexieEdgeId)) {
            return Optional.empty();
        }
        Map<Long, DesiredEdge> map = SYNCED_EDGES_BY_DIM.get(normalizeDimension(dimensionId));
        if (map == null) {
            return Optional.empty();
        }
        DesiredEdge synced = map.get(hexieEdgeId);
        return synced == null ? Optional.empty() : Optional.of(synced.ref());
    }

    /** Thread-safe reverse lookup from a Create node pair to its synced HeXie edge ID. */
    public static Optional<Long> lookupHexieEdgeId(String dimensionId, TrackNode a, TrackNode b) {
        if (a == null || b == null) {
            return Optional.empty();
        }
        String dim = normalizeDimension(dimensionId);
        long id = edgeId(dim, a.getLocation(), b.getLocation());
        Map<Long, DesiredEdge> map = SYNCED_EDGES_BY_DIM.get(dim);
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

    /**
     * This change detector lives only for the duration of the server. Include object identity
     * because signals and switches retain live Create references even when positions match.
     * Persisted node and edge ids continue to depend only on the dimension and coordinates.
     */
    private static long computeGraphDigest(GlobalRailwayManager railways) {
        long digest = 0x1000_0000_01B3L;
        boolean railx = RailxCompat.isLoaded();
        for (TrackGraph graph : railways.trackNetworks.values()) {
            if (graph == null) continue;
            long graphHash = graph.id.getMostSignificantBits() ^ graph.id.getLeastSignificantBits();
            graphHash = mix64(graphHash ^ System.identityHashCode(graph));
            for (TrackNodeLocation loc : graph.getNodes()) {
                TrackNode node = graph.locateNode(loc);
                if (node != null) graphHash += nodeDigest(graph, node, loc, railx);
            }
            digest += mix64(graphHash);
        }
        return mix64(digest);
    }

    private static long nodeDigest(TrackGraph graph, TrackNode node, TrackNodeLocation loc, boolean railx) {
        long h = mix64(System.identityHashCode(node) ^ ((long) node.getNetId() << 32));
        h = mix64(h ^ Objects.hashCode(loc.getDimension()));
        h = mixVec(h, loc.getLocation());
        h = mixVec(h, node.getNormal());
        if (railx) {
            var target = RailxCompat.splitTarget(node);
            if (target != null) h = mix64(h ^ target.getMostSignificantBits() ^ target.getLeastSignificantBits());
        }

        // Combine per node before adding to the graph. Equal-length rewiring must change the
        // result, while reordering a map's entries must leave it unchanged.
        Map<TrackNode, TrackEdge> connections = graph.getConnectionsFrom(node);
        if (connections == null || connections.isEmpty()) return h;
        long outgoing = 0L;
        for (TrackEdge edge : connections.values()) {
            if (edge == null) continue;
            long e = mix64(System.identityHashCode(edge) ^ ((long) System.identityHashCode(edge.node2) << 32));
            e = mix64(e ^ Double.doubleToLongBits(edge.getLength()));
            TrackMaterial material = edge.getTrackMaterial();
            if (material != null) e = mix64(e ^ Objects.hashCode(material.id));
            if (edge.isTurn()) e = mix64(e ^ hashBezierConnection(edge.getTurn()));
            outgoing += e;
        }
        return mix64(h ^ outgoing);
    }

    /** One temporary snapshot per loaded level, populated before any live graph is edited. */
    private static final class DimensionTracks {
        final ServerLevel level;
        final Map<Long, DesiredEdge> edges = new LinkedHashMap<>();
        final Map<Long, CreateNodeRef> nodes = new HashMap<>();
        final Map<Long, PortalLink> portals = new LinkedHashMap<>();

        DimensionTracks(ServerLevel level) {
            this.level = level;
        }

        void reconcile(String dim, boolean forceFull) {
            boolean first = INITIALIZED_DIMS.add(dim) || forceFull;
            reconcileNodes(dim, nodes);
            reconcileDimensionEdges(level, dim, edges, first);
            reconcileDimensionPortals(level, dim, portals);
        }
    }

    private static void syncAllDimensions(MinecraftServer server, boolean forceFull) {
        GlobalRailwayManager railways = Create.RAILWAYS;
        if (server == null || railways == null || railways.trackNetworks == null) return;
        Map<String, DimensionTracks> levels = new LinkedHashMap<>();
        for (ServerLevel level : server.getAllLevels()) {
            levels.put(level.dimension().location().toString(), new DimensionTracks(level));
        }
        if (levels.isEmpty()) return;

        for (TrackGraph graph : railways.trackNetworks.values()) {
            if (graph == null || graph.isEmpty()) continue;
            for (TrackNodeLocation loc : graph.getNodes()) {
                TrackNode node = graph.locateNode(loc);
                if (node != null) collectNode(levels, graph, loc, node);
            }
        }
        levels.forEach((dim, tracks) -> tracks.reconcile(dim, forceFull));
    }

    private static void collectNode(Map<String, DimensionTracks> levels, TrackGraph graph,
                                    TrackNodeLocation loc, TrackNode node) {
        String dim = dimensionIdOf(loc);
        long id = nodeId(dim, loc);
        DimensionTracks tracks = levels.get(dim);
        if (tracks != null) tracks.nodes.put(id, new CreateNodeRef(graph, node));

        var connections = graph.getConnectionsFrom(node);
        if (connections == null) return;
        for (var entry : connections.entrySet()) {
            TrackNode other = entry.getKey();
            TrackEdge edge = entry.getValue();
            if (other == null || edge == null) continue;
            TrackNodeLocation next = other.getLocation();
            String otherDim = dimensionIdOf(next);
            if (edge.isInterDimensional() || !dim.equals(otherDim)) {
                collectPortalLink(levels, dim, id, otherDim, nodeId(otherDim, next));
            } else if (tracks != null) {
                DesiredEdge desired = canonicalEdge(dim, graph, node, id, other, edge);
                if (desired != null) tracks.edges.put(desired.edgeId(), desired);
            }
        }
    }

    private static DesiredEdge canonicalEdge(String dim, TrackGraph graph, TrackNode u, long uId,
                                              TrackNode v, TrackEdge edge) {
        int order = compareLocations(u.getLocation(), v.getLocation());
        if (order == 0 || !usable(edge)) return null;
        var reverseConnections = graph.getConnectionsFrom(v);
        TrackEdge reverse = reverseConnections == null ? null : reverseConnections.get(u);
        boolean inverted = order > 0;
        if (inverted && usable(reverse)) return null; // Process the canonical direction once.

        long vId = nodeId(dim, v.getLocation());
        long from = inverted ? vId : uId;
        long to = inverted ? uId : vId;
        long id = canonicalEdgeId(dim, from, to);
        // Create renders only the primary curve. Its direction can differ from the stored one.
        boolean primaryReversed = edge.isTurn() && !edge.getTurn().primary
                && reverse != null && reverse.isTurn() && reverse.getTurn().primary && usable(reverse);
        TrackEdge sample = primaryReversed ? reverse : edge;
        CreateEdgeRef ref = new CreateEdgeRef(graph, inverted ? v : u, inverted ? u : v, sample,
                inverted != primaryReversed);
        return new DesiredEdge(id, from, to, ref, computeSignature(graph, from, to, sample, ref.edgeInverted()));
    }

    private static boolean usable(TrackEdge edge) {
        if (edge == null) return false;
        double length = edge.getLength();
        return Double.isFinite(length) && length > 1e-6;
    }

    private static void collectPortalLink(Map<String, DimensionTracks> levels,
                                          String dimU, long nodeIdU, String dimV, long nodeIdV) {
        int dimCmp = dimU.compareTo(dimV);
        boolean swap = dimCmp > 0 || (dimCmp == 0 && Long.compare(nodeIdU, nodeIdV) > 0);
        String fromDim = swap ? dimV : dimU;
        long fromNode = swap ? nodeIdV : nodeIdU;
        String toDim = swap ? dimU : dimV;
        long toNode = swap ? nodeIdU : nodeIdV;

        long portalId = packPortalId(fromDim, fromNode, toDim, toNode);
        DimensionTracks from = levels.get(fromDim);
        DimensionTracks to = levels.get(toDim);
        DimensionTracks loaded = from != null ? from : to;
        if (loaded == null || loaded.portals.containsKey(portalId)) return;
        PortalLink link = new PortalLink(portalId, Id.parse(fromDim), fromNode, Id.parse(toDim), toNode, true);
        if (from != null) from.portals.put(portalId, link);
        if (to != null) to.portals.put(portalId, link);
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

        Map<Long, DesiredEdge> synced = SYNCED_EDGES_BY_DIM.computeIfAbsent(dim, k -> new ConcurrentHashMap<>());
        TrackEdgeUpdates updates = new TrackEdgeUpdates(net.graph());
        updates.removeMissing(synced.keySet(), desired.keySet(), prunePersistedStale, CreateTrackGraphBridge::isCreateEdge);

        for (DesiredEdge want : desired.values()) {
            long id = want.edgeId();
            DesiredEdge previous = synced.get(id);
            if (previous == null || !previous.signature().equals(want.signature()) || !net.hasEdge(id)) {
                try {
                    updates.replaceIfChanged(sampleCanonicalEdge(want));
                } catch (RuntimeException ex) {
                    LOGGER.debug("Skipping non-sampleable Create edge {} in {}: {}", id, dim, ex.getMessage());
                    continue;
                }
            }
            // A split or merge can change the live graph references without changing the shape.
            synced.put(id, want);
        }
        long revision = net.topologyRevision();
        updates.applyTo(sink);
        synced.keySet().retainAll(desired.keySet());
        // A RailX split can change ownership or its partner without changing any sampled rail.
        if (!desired.isEmpty() && net.topologyRevision() == revision) {
            net.invalidateConnections();
        }
    }

    private static void reconcileDimensionPortals(
            ServerLevel level, String dim, Map<Long, PortalLink> desiredPortals) {
        ExternalTrackSink sink = NeoForgeHexieServerState.externalTrackSink(level);
        if (sink == null) {
            return;
        }
        Map<Long, PortalLink> syncedPortals = PORTALS_BY_DIM.computeIfAbsent(dim, k -> new ConcurrentHashMap<>());
        syncedPortals.keySet().removeIf(id -> {
            if (desiredPortals.containsKey(id)) return false;
            sink.removePortalLink(id);
            return true;
        });
        desiredPortals.forEach((id, link) -> {
            if (!link.equals(syncedPortals.get(id))) {
                sink.addPortalLink(link);
                syncedPortals.put(id, link);
            }
        });
    }

    private static EdgeGeometry sampleCanonicalEdge(DesiredEdge want) {
        CreateEdgeRef ref = want.ref();
        TrackGraph samplingGraph = RailxCompat.connected(Create.RAILWAYS, ref.graph());
        EdgeGeometry geom = CreateTrackGeometry.sampleToEdgeGeometry(
                want.edgeId(), want.fromNodeId(), want.toNodeId(), 1L, samplingGraph, ref.edge());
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
        return new EdgeGeometry(want.edgeId(), want.fromNodeId(), want.toNodeId(), geom.geometryRevision(), revPoints, revRolls);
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

    private static String dimensionIdOf(TrackNodeLocation loc) {
        ResourceKey<Level> key = loc.getDimension();
        return key != null ? key.location().toString() : "minecraft:overworld";
    }

    private static long quantizeCoordX(TrackNodeLocation loc, Vec3 pos) {
        return pos != null ? Math.round(pos.x * NODE_COORD_QUANTIZE) : (long) loc.getX() * 512L;
    }

    private static long quantizeCoordY(TrackNodeLocation loc, Vec3 pos) {
        return pos != null
                ? Math.round(pos.y * NODE_COORD_QUANTIZE)
                : (long) loc.getY() * 512L + (long) loc.yOffsetPixels * 64L;
    }

    private static long quantizeCoordZ(TrackNodeLocation loc, Vec3 pos) {
        return pos != null ? Math.round(pos.z * NODE_COORD_QUANTIZE) : (long) loc.getZ() * 512L;
    }

    private static int compareLocations(TrackNodeLocation a, TrackNodeLocation b) {
        Vec3 pa = a.getLocation();
        Vec3 pb = b.getLocation();
        int c = Long.compare(quantizeCoordX(a, pa), quantizeCoordX(b, pb));
        if (c != 0) return c;
        c = Long.compare(quantizeCoordY(a, pa), quantizeCoordY(b, pb));
        if (c != 0) return c;
        c = Long.compare(quantizeCoordZ(a, pa), quantizeCoordZ(b, pb));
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
