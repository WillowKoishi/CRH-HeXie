package willow.train.hexie.compat.create.track;

import com.mojang.logging.LogUtils;
import com.simibubi.create.Create;
import com.simibubi.create.content.trains.GlobalRailwayManager;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.simibubi.create.content.trains.graph.TrackNodeLocation;
import com.simibubi.create.content.trains.track.BezierConnection;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import com.simibubi.create.content.trains.track.TrackMaterial;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.LevelEvent;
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
import willow.train.hexie.track.graph.TrackSampleRetries;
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

    private static final int EDIT_BATCH_TICKS = 5;
    private static final double NODE_COORD_QUANTIZE = 1024.0;

    public record CreateEdgeRef(
            TrackGraph graph,
            TrackNode from,
            TrackNode to,
            TrackEdge edge,
            boolean edgeInverted) {}

    /** RailX's coincident nodes share a spatial id but keep distinct physical owners. */
    public record CreateNodeRef(TrackGraph graph, TrackNode node, CreateNodeRef next) {
        public CreateNodeRef(TrackGraph graph, TrackNode node) { this(graph, node, null); }

        /** Each pair is visited once while walking coincident owners. */
        public CreateNodeRef nextPartner() {
            if (next == null) return null;
            UUID target = RailxCompat.splitTarget(node);
            if (target == null) return null;
            for (var candidate = next; candidate != null; candidate = candidate.next) {
                if (target.equals(candidate.graph.id) && graph.id.equals(RailxCompat.splitTarget(candidate.node))) {
                    return candidate;
                }
            }
            return null;
        }
    }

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
            ResourceLocation materialId,
            boolean edgeInverted) {}

    private record DesiredEdge(
            long edgeId,
            long fromNodeId,
            long toNodeId,
            CreateEdgeRef ref,
            TrackEdge opposite,
            UUID fromPartner,
            UUID toPartner,
            EdgeSignature signature) {
        TrackGraph samplingGraph(Map<UUID, TrackGraph> connected) {
            return samplingGraph(ref, fromPartner, toPartner, connected);
        }

        // A merged RailX view searches its member graphs. Only split endpoints can have
        // adjacent curves outside their own physical graph.
        static TrackGraph samplingGraph(CreateEdgeRef ref, UUID fromPartner, UUID toPartner,
                                        Map<UUID, TrackGraph> connected) {
            TrackGraph graph = ref.graph();
            if (ref.edge().isTurn() || (fromPartner == null && toPartner == null)) return graph;
            return connected.computeIfAbsent(graph.id, id -> RailxCompat.connected(graph));
        }
    }

    private static final AtomicBoolean REGISTERED = new AtomicBoolean(false);
    // Only the server updates graph ownership. Lookup tables remain available to train workers.
    private static final Map<UUID, GraphIndex> GRAPHS = new HashMap<>();
    private static final Map<String, DimensionTracks> APPLIED = new ConcurrentHashMap<>();
    private static final Map<String, TrackSampleRetries<DesiredEdge>> RETRIES = new HashMap<>();
    private static final Set<String> LOADED = new HashSet<>();
    private static int tickCounter;
    private static volatile long syncGeneration = 0L;

    public static long syncGeneration() {
        return syncGeneration;
    }

    private CreateTrackGraphBridge() {}

    static void refreshCurves(TrackBlockEntity track, Set<UUID> graphs) {
        if (!(track.getLevel() instanceof ServerLevel level)) return;
        String dim = level.dimension().location().toString();
        DimensionTracks tracks = APPLIED.get(dim);
        if (tracks == null) return;
        for (var curve : track.getConnections().values()) {
            var a = curve.starts.getFirst();
            var b = curve.starts.getSecond();
            var from = new TrackNodeLocation.DiscoveredLocation(level, a).withYOffset(curve.yOffsetAt(a));
            var to = new TrackNodeLocation.DiscoveredLocation(level, b).withYOffset(curve.yOffsetAt(b));
            long base = edgeId(dim, from, to);
            DesiredEdge primary = tracks.edges.get(base);
            if (primary != null) refreshCurve(primary, curve, graphs);
            for (var node = tracks.nodes.get(nodeId(from)); node != null; node = node.next) {
                if (primary != null && primary.ref.graph == node.graph) continue;
                DesiredEdge other = tracks.edges.get(parallelId(base, node.graph.id));
                if (other != null) refreshCurve(other, curve, graphs);
            }
        }
    }

    private static void refreshCurve(DesiredEdge installed, BezierConnection curve, Set<UUID> graphs) {
        var ref = installed.ref;
        if (!ref.edge.isTurn()) return;
        BezierConnection original = ref.edge.getTurn();
        var start = original.bePositions.getFirst();
        BezierConnection oriented = start.equals(curve.bePositions.getFirst()) ? curve : curve.secondary();
        if (!start.equals(oriented.bePositions.getFirst())
                || !original.bePositions.getSecond().equals(oriented.bePositions.getSecond())) return;
        long shape = hashBezierConnection(oriented);
        TrackMaterial material = oriented.getMaterial();
        if (installed.signature.bezierHash == shape
                && Objects.equals(installed.signature.materialId, material == null ? null : material.id)) return;
        if (original == oriented || (original.getMaterial() == material && hashBezierConnection(original) == shape)) {
            CreateCurveOverrides.forget(original);
        } else {
            CreateCurveOverrides.replace(original, oriented);
        }
        graphs.add(ref.graph.id);
    }

    private static void forgetCurve(DesiredEdge old, DesiredEdge replacement) {
        if (old != null && old.ref.edge.isTurn() &&
                (replacement == null || old.ref.edge.getTurn() != replacement.ref.edge.getTurn())) {
            CreateCurveOverrides.forget(old.ref.edge.getTurn());
        }
    }

    /** Registers NeoForge server lifecycle and tick hooks (idempotent). */
    public static void register() {
        if (!REGISTERED.compareAndSet(false, true)) {
            return;
        }
        NeoForge.EVENT_BUS.addListener(CreateTrackGraphBridge::onServerStarted);
        NeoForge.EVENT_BUS.addListener(CreateTrackGraphBridge::onServerStopping);
        NeoForge.EVENT_BUS.addListener(CreateTrackGraphBridge::onLevelLoad);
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
        DimensionTracks tracks = APPLIED.get(normalizeDimension(dimensionId));
        DesiredEdge synced = tracks == null ? null : tracks.edges.get(hexieEdgeId);
        return synced == null ? Optional.empty() : Optional.of(synced.ref());
    }

    /** Thread-safe reverse lookup from a Create node pair to its synced HeXie edge ID. */
    public static Optional<Long> lookupHexieEdgeId(String dimensionId, TrackNode a, TrackNode b) {
        if (a == null || b == null) {
            return Optional.empty();
        }
        String dim = normalizeDimension(dimensionId);
        long id = edgeId(dim, a.getLocation(), b.getLocation());
        DimensionTracks tracks = APPLIED.get(dim);
        if (tracks == null) return Optional.empty();
        DesiredEdge primary = tracks.edges.get(id);
        if (primary != null && ((primary.ref.from == a && primary.ref.to == b)
                || (primary.ref.from == b && primary.ref.to == a))) return Optional.of(id);
        for (CreateNodeRef ref = tracks.nodes.get(nodeId(a.getLocation())); ref != null; ref = ref.next) {
            if (ref.node != a) continue;
            long parallel = parallelId(id, ref.graph.id);
            return tracks.edges.containsKey(parallel) ? Optional.of(parallel) : Optional.empty();
        }
        return primary == null ? Optional.empty() : Optional.of(id);
    }

    private static long parallelId(long edge, UUID graph) {
        long h = mix64(edge ^ graph.getMostSignificantBits());
        return CREATE_EDGE_TAG | (mix64(h ^ graph.getLeastSignificantBits()) & ~TAG_MASK);
    }

    /** Preserve existing position-based IDs across ordinary merges; disambiguate real parallel owners. */
    private static long ownedEdgeId(String dim, TrackGraph graph, TrackNode from, TrackNode to,
                                    long base, DimensionEdits delta) {
        DesiredEdge assigned = delta.edges.get(base);
        if (assigned != null && assigned.ref.graph != graph) return parallelId(base, graph.id);
        DimensionTracks live = APPLIED.get(dim);
        if (live == null) return base;
        DesiredEdge previous = live.edges.get(base);
        if (previous != null && previous.ref.graph.id.equals(graph.id)) return base;
        // A second owner must keep its ID even when the original graph has since been removed.
        long parallel = parallelId(base, graph.id);
        if (live.edges.containsKey(parallel)) return parallel;
        if (previous == null) return base;
        TrackGraph other = Create.RAILWAYS.trackNetworks.get(previous.ref.graph.id);
        if (other == null) return base;
        TrackNode a = other.locateNode(from.getLocation());
        TrackNode b = other.locateNode(to.getLocation());
        if (a == null || b == null) return base;
        var forward = other.getConnectionsFrom(a);
        var reverse = other.getConnectionsFrom(b);
        return (forward != null && forward.containsKey(b)) || (reverse != null && reverse.containsKey(a))
                ? parallelId(base, graph.id) : base;
    }

    public static Optional<CreateNodeRef> lookupNode(String dimensionId, long hexieNodeId) {
        if (!isCreateNode(hexieNodeId)) {
            return Optional.empty();
        }
        DimensionTracks tracks = APPLIED.get(normalizeDimension(dimensionId));
        return tracks == null ? Optional.empty() : Optional.ofNullable(tracks.nodes.get(hexieNodeId));
    }

    private static void onServerStarted(ServerStartedEvent event) {
        clearState();
        // Before restoring consists, also prune persisted edges in dimensions that are now empty.
        // Give coincident edges a stable primary owner across restarts.
        syncAllDimensions(event.getServer(), new TreeSet<>(Create.RAILWAYS.trackNetworks.keySet()), true);
    }

    private static void onServerStopping(ServerStoppingEvent event) {
        clearState();
    }

    private static void onLevelLoad(LevelEvent.Load event) {
        if (event.getLevel() instanceof ServerLevel level) LOADED.add(level.dimension().location().toString());
    }

    private static void onServerTickPost(ServerTickEvent.Post event) {
        if (++tickCounter < EDIT_BATCH_TICKS) return;
        tickCounter = 0;
        Set<UUID> changed = CreateTrackChanges.takeGraphs();
        if (changed.isEmpty() && LOADED.isEmpty() && RETRIES.isEmpty()) return;
        if (!LOADED.isEmpty()) {
            changed = new HashSet<>(changed);
            for (var entry : GRAPHS.entrySet()) {
                if (!Collections.disjoint(entry.getValue().levels.keySet(), LOADED)) changed.add(entry.getKey());
            }
        }
        syncAllDimensions(event.getServer(), changed, false);
        LOADED.clear();
    }

    private static void clearState() {
        GRAPHS.clear();
        APPLIED.clear();
        CreateCurveOverrides.clear();
        RETRIES.clear();
        LOADED.clear();
        CreateTrackChanges.clear();
        tickCounter = 0;
        syncGeneration = 0L;
    }

    private static final class DimensionTracks {
        final Map<Long, DesiredEdge> edges = new ConcurrentHashMap<>();
        final Map<Long, CreateNodeRef> nodes = new ConcurrentHashMap<>();
        final Map<Long, PortalLink> portals = new HashMap<>();
    }

    // Keep only IDs per physical graph. A split/merge can transfer an ID between graphs in one batch.
    private static final class OwnedIds {
        final LongArrayList edges = new LongArrayList();
        final LongArrayList nodes = new LongArrayList();
        final LongArrayList portals = new LongArrayList();
    }

    private static final class GraphIndex {
        final Map<String, OwnedIds> levels = new HashMap<>();
        final Set<UUID> neighbours = new HashSet<>();

        OwnedIds ids(String dim) {
            return levels.computeIfAbsent(dim, k -> new OwnedIds());
        }
    }

    private static final class DimensionEdits {
        final LongOpenHashSet oldEdges = new LongOpenHashSet();
        final LongOpenHashSet oldNodes = new LongOpenHashSet();
        final Set<UUID> owners = new HashSet<>();
        final LongOpenHashSet oldPortals = new LongOpenHashSet();
        final Long2ObjectLinkedOpenHashMap<DesiredEdge> edges = new Long2ObjectLinkedOpenHashMap<>();
        final Long2ObjectOpenHashMap<CreateNodeRef> nodes = new Long2ObjectOpenHashMap<>();
        final Long2ObjectOpenHashMap<PortalLink> portals = new Long2ObjectOpenHashMap<>();

        void include(UUID owner, OwnedIds ids) {
            owners.add(owner);
            oldEdges.addAll(ids.edges);
            oldNodes.addAll(ids.nodes);
            oldPortals.addAll(ids.portals);
        }
    }

    private static void syncAllDimensions(MinecraftServer server, Set<UUID> edits, boolean initial) {
        Map<UUID, TrackGraph> samplingGraphs = new HashMap<>();
        Map<String, DimensionEdits> batch = new HashMap<>();
        Set<UUID> neighbours = new HashSet<>();
        // A straight can snap to a curve across a RailX boundary. Include the old and new partner.
        for (UUID id : edits) {
            GraphIndex previous = GRAPHS.get(id);
            if (previous != null) neighbours.addAll(previous.neighbours);
            GraphIndex current = refreshGraph(id, samplingGraphs, batch);
            if (current != null) neighbours.addAll(current.neighbours);
        }
        for (UUID id : neighbours) {
            if (!edits.contains(id)) refreshGraph(id, samplingGraphs, batch);
        }

        boolean changed = false;
        for (ServerLevel level : server.getAllLevels()) {
            String dim = level.dimension().location().toString();
            DimensionEdits delta = batch.get(dim);
            boolean load = LOADED.contains(dim);
            if (delta == null && !initial && !load && !RETRIES.containsKey(dim)) continue;
            if (delta == null) delta = new DimensionEdits();
            if (load) {
                RETRIES.remove(dim);
                DimensionTracks old = APPLIED.get(dim);
                if (old != null) old.nodes.clear();
                if (old != null) {
                    delta.oldEdges.addAll(old.edges.keySet());
                    delta.oldPortals.addAll(old.portals.keySet());
                }
            }
            var retry = RETRIES.get(dim);
            if (retry != null) {
                DimensionEdits target = delta;
                retry.collectDue((id, edge) -> {
                    if (!target.oldEdges.contains(id.longValue())) target.edges.putIfAbsent(id.longValue(), edge);
                });
                if (delta.edges.isEmpty() && !batch.containsKey(dim)) continue;
            }
            changed |= reconcile(level, dim, delta, samplingGraphs);
        }
        if (changed) {
            CreateTrackChanges.tracksApplied(edits, neighbours);
            syncGeneration++;
        }
    }

    private static GraphIndex refreshGraph(UUID id, Map<UUID, TrackGraph> samplingGraphs,
                                           Map<String, DimensionEdits> batch) {
        GraphIndex previous = GRAPHS.remove(id);
        if (previous != null) {
            previous.levels.forEach((dim, ids) -> batch.computeIfAbsent(dim, k -> new DimensionEdits()).include(id, ids));
        }
        GlobalRailwayManager railways = Create.RAILWAYS;
        TrackGraph graph = railways.trackNetworks.get(id);
        if (graph == null) return null;
        GraphIndex index = new GraphIndex();
        for (TrackNodeLocation loc : graph.getNodes()) {
            TrackNode node = graph.locateNode(loc);
            if (node == null) continue;
            UUID partner = RailxCompat.splitTarget(node);
            if (partner != null) index.neighbours.add(partner);
            String dim = dimensionIdOf(loc);
            long nodeId = nodeId(dim, loc);
            DimensionEdits delta = batch.computeIfAbsent(dim, k -> new DimensionEdits());
            OwnedIds ids = index.ids(dim);
            ids.nodes.add(nodeId);
            delta.owners.add(id);
            delta.nodes.put(nodeId, new CreateNodeRef(graph, node, delta.nodes.get(nodeId)));
            var connections = graph.getConnectionsFrom(node);
            if (connections == null) continue;
            for (var entry : connections.entrySet()) {
                TrackNode other = entry.getKey();
                TrackEdge edge = entry.getValue();
                if (other == null || edge == null) continue;
                TrackNodeLocation next = other.getLocation();
                String otherDim = dimensionIdOf(next);
                if (edge.isInterDimensional() || !dim.equals(otherDim)) {
                    collectPortalLink(batch, index, dim, nodeId, otherDim, nodeId(otherDim, next));
                    continue;
                }
                DesiredEdge desired = canonicalEdge(dim, graph, samplingGraphs, node, nodeId, partner, other, edge, delta);
                if (desired == null) continue;
                ids.edges.add(desired.edgeId());
                delta.edges.put(desired.edgeId(), desired);
            }
        }
        GRAPHS.put(id, index);
        return index;
    }

    private static DesiredEdge canonicalEdge(String dim, TrackGraph graph, Map<UUID, TrackGraph> samplingGraphs,
                                             TrackNode u, long uId, UUID uPartner, TrackNode v, TrackEdge edge, DimensionEdits delta) {
        int order = compareLocations(u.getLocation(), v.getLocation());
        if (order == 0 || !usable(edge)) return null;
        var reverseConnections = graph.getConnectionsFrom(v);
        TrackEdge reverse = reverseConnections == null ? null : reverseConnections.get(u);
        boolean inverted = order > 0;
        if (inverted && usable(reverse)) return null; // Process the canonical direction once.

        long vId = nodeId(dim, v.getLocation());
        long from = inverted ? vId : uId;
        long to = inverted ? uId : vId;
        long id = ownedEdgeId(dim, graph, u, v, canonicalEdgeId(dim, from, to), delta);
        // Create renders only the primary curve. Its direction can differ from the stored one.
        boolean primaryReversed = edge.isTurn() && !edge.getTurn().primary
                && reverse != null && reverse.isTurn() && reverse.getTurn().primary && usable(reverse);
        TrackEdge sample = primaryReversed ? reverse : edge;
        CreateEdgeRef ref = new CreateEdgeRef(graph, inverted ? v : u, inverted ? u : v, sample,
                inverted != primaryReversed);
        UUID vPartner = RailxCompat.splitTarget(v);
        TrackGraph connected = DesiredEdge.samplingGraph(ref, uPartner, vPartner, samplingGraphs);
        return new DesiredEdge(id, from, to, ref, primaryReversed ? edge : reverse,
                inverted ? vPartner : uPartner, inverted ? uPartner : vPartner,
                computeSignature(graph, connected, from, to, sample, ref.edgeInverted()));
    }

    private static boolean usable(TrackEdge edge) {
        if (edge == null) return false;
        double length = edge.getLength();
        return Double.isFinite(length) && length > 1e-6;
    }

    private static void collectPortalLink(Map<String, DimensionEdits> levels, GraphIndex index,
                                          String dimU, long nodeIdU, String dimV, long nodeIdV) {
        int dimCmp = dimU.compareTo(dimV);
        boolean swap = dimCmp > 0 || (dimCmp == 0 && Long.compare(nodeIdU, nodeIdV) > 0);
        String fromDim = swap ? dimV : dimU;
        long fromNode = swap ? nodeIdV : nodeIdU;
        String toDim = swap ? dimU : dimV;
        long toNode = swap ? nodeIdU : nodeIdV;

        long portalId = packPortalId(fromDim, fromNode, toDim, toNode);
        DimensionEdits from = levels.computeIfAbsent(fromDim, k -> new DimensionEdits());
        if (from.portals.containsKey(portalId)) return;
        PortalLink link = new PortalLink(portalId, Id.parse(fromDim), fromNode, Id.parse(toDim), toNode, true);
        from.portals.put(portalId, link);
        index.ids(fromDim).portals.add(portalId);
        levels.computeIfAbsent(toDim, k -> new DimensionEdits()).portals.put(portalId, link);
        index.ids(toDim).portals.add(portalId);
    }

    private static boolean reconcile(ServerLevel level, String dim, DimensionEdits delta,
                                     Map<UUID, TrackGraph> samplingGraphs) {
        TrackNetwork net = NeoForgeHexieServerState.trackNetwork(level);
        ExternalTrackSink sink = NeoForgeHexieServerState.externalTrackSink(level);
        boolean first = !APPLIED.containsKey(dim);
        DimensionTracks live = APPLIED.computeIfAbsent(dim, k -> new DimensionTracks());
        TrackEdgeUpdates updates = new TrackEdgeUpdates(net.graph());
        // Compute deletions only after every edited graph has supplied its new ownership.
        delta.oldEdges.removeAll(delta.edges.keySet());
        var retry = RETRIES.get(dim);
        if (retry != null) delta.oldEdges.forEach((long id) -> retry.discard(id));
        updates.removeMissing(delta.oldEdges, delta.edges.keySet(), first, CreateTrackGraphBridge::isCreateEdge);
        for (var it = delta.edges.long2ObjectEntrySet().fastIterator(); it.hasNext();) {
            DesiredEdge want = it.next().getValue();
            DesiredEdge old = live.edges.get(want.edgeId);
            if (old != null && old.signature.equals(want.signature) && net.hasEdge(want.edgeId)) {
                if (retry != null) retry.discard(want.edgeId);
                if (old.equals(want)) it.remove();
                continue;
            }
            try {
                updates.replaceIfChanged(sampleCanonicalEdge(want, want.samplingGraph(samplingGraphs)));
            } catch (RuntimeException ex) {
                if (RETRIES.computeIfAbsent(dim, k -> new TrackSampleRetries<>()).failed(want.edgeId, want)) {
                    LOGGER.warn("Create edge {} in {} could not be sampled, keeping it pending", want.edgeId, dim, ex);
                }
                it.remove();
            }
        }
        long revision = net.topologyRevision();
        updates.applyTo(sink);
        if (retry != null) {
            for (DesiredEdge edge : delta.edges.values()) {
                if (retry.discard(edge.edgeId)) CreateTrackChanges.pointsChanged(edge.ref.graph());
            }
            if (retry.isEmpty()) RETRIES.remove(dim);
        }
        LongOpenHashSet reconnected = null;
        boolean edgesChanged = !delta.edges.isEmpty();
        for (long id : delta.oldEdges) {
            DesiredEdge removed = live.edges.remove(id);
            forgetCurve(removed, null);
            edgesChanged |= removed != null;
        }
        for (DesiredEdge edge : delta.edges.values()) {
            DesiredEdge old = live.edges.put(edge.edgeId, edge);
            forgetCurve(old, edge);
            if (first || old == null) continue;
            if (!old.ref.graph.id.equals(edge.ref.graph.id)
                    || !Objects.equals(old.fromPartner, edge.fromPartner)
                    || !Objects.equals(old.toPartner, edge.toPartner)
                    || (old.opposite == null) != (edge.opposite == null)) {
                if (reconnected == null) reconnected = new LongOpenHashSet();
                reconnected.add(edge.edgeId);
            }
        }
        delta.oldNodes.addAll(delta.nodes.keySet());
        for (long id : delta.oldNodes) {
            CreateNodeRef before = live.nodes.get(id);
            CreateNodeRef after = delta.nodes.get(id);
            for (var ref = before; ref != null; ref = ref.next) {
                if (!delta.owners.contains(ref.graph.id)) after = new CreateNodeRef(ref.graph, ref.node, after);
            }
            if (after == null) live.nodes.remove(id);
            else if (!after.equals(before)) live.nodes.put(id, after);
        }
        for (long id : delta.oldPortals) {
            if (!delta.portals.containsKey(id) && live.portals.remove(id) != null) sink.removePortalLink(id);
        }
        for (PortalLink link : delta.portals.values()) {
            if (link.equals(live.portals.get(link.portalId()))) continue;
            sink.addPortalLink(link);
            live.portals.put(link.portalId(), link);
        }
        // Ownership, reverse edges and split partners can change without a geometry patch.
        if (reconnected != null) net.sourceConnectionsChanged(reconnected);
        return first || edgesChanged || net.topologyRevision() != revision;
    }

    private static EdgeGeometry sampleCanonicalEdge(DesiredEdge want, TrackGraph samplingGraph) {
        CreateEdgeRef ref = want.ref();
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
            TrackGraph graph, TrackGraph endpointGraph, long fromNodeId, long toNodeId, TrackEdge edge, boolean edgeInverted) {
        BezierConnection turn = edge.isTurn() ? CreateCurveOverrides.curve(edge) : null;
        Vec3 p0 = turn != null ? turn.starts.getFirst() : edge.getPosition(endpointGraph, 0.0);
        Vec3 p1 = turn != null ? turn.starts.getSecond() : edge.getPosition(endpointGraph, 1.0);
        Vec3 n0 = edge.node1.getNormal();
        Vec3 n1 = edge.node2.getNormal();
        if (n0 == null) {
            n0 = new Vec3(0.0, 1.0, 0.0);
        }
        if (n1 == null) {
            n1 = new Vec3(0.0, 1.0, 0.0);
        }
        TrackMaterial mat = turn == null ? edge.getTrackMaterial() : turn.getMaterial();
        long bezierHash;
        if (edge.isTurn()) {
            bezierHash = hashBezierConnection(turn);
        } else {
            double height = TrackRailSurface.surfaceHeight(mat);
            var start = CreateTrackGeometry.findAdjacentCurveJoint(endpointGraph, graph, edge.node1, p0, p1, height);
            var end = CreateTrackGeometry.findAdjacentCurveJoint(endpointGraph, graph, edge.node2, p1, p0, height);
            bezierHash = hashJoint(start) ^ Long.rotateLeft(hashJoint(end), 17);
        }
        ResourceLocation matId = mat == null ? null : mat.id;
        return new EdgeSignature(
                fromNodeId, toNodeId,
                p0.x, p0.y, p0.z,
                p1.x, p1.y, p1.z,
                n0.x, n0.y, n0.z,
                n1.x, n1.y, n1.z,
                edge.isTurn(),
                turn == null ? edge.getLength() : turn.getLength(),
                bezierHash,
                matId,
                edgeInverted);
    }

    private static long hashBezierConnection(BezierConnection c) {
        if (c == null) return 0L;
        long h = 0x517C_C1B7_2722_0A95L;
        h = mix64(h ^ (c.primary ? 1L : 0L));
        h = mix64(h ^ c.bePositions.getFirst().asLong());
        h = mix64(h ^ c.bePositions.getSecond().asLong());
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

    private static long hashJoint(CreateTrackGeometry.AdjacentJoint joint) {
        if (joint == null) return 0L;
        long hash = hashBezierConnection(joint.curve());
        return joint.first() ? hash : ~hash;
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
