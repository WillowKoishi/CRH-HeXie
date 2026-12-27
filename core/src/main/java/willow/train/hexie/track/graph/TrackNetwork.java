package willow.train.hexie.track.graph;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.LongPredicate;
import java.util.function.Predicate;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.track.engine.ArcLengthTable;
import willow.train.hexie.track.engine.BoundaryPort;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.track.engine.Direction;
import willow.train.hexie.track.engine.EdgeGeometry;
import willow.train.hexie.track.engine.EndState;
import willow.train.hexie.track.engine.Id;
import willow.train.hexie.track.engine.RailwayGraph;
import willow.train.hexie.track.engine.RegionKey;
import willow.train.hexie.track.engine.RegionPatch;
import willow.train.hexie.track.engine.RegionSnapshot;
import willow.train.hexie.track.engine.RouteCursor;
import willow.train.hexie.track.engine.RouteSearch;
import willow.train.hexie.track.engine.SignalAnchor;
import willow.train.hexie.track.engine.SignalPathIndex;
import willow.train.hexie.track.spi.EdgeAttributes;
import willow.train.hexie.track.spi.ExternalTrackSink;
import willow.train.hexie.track.spi.PortalLink;
import willow.train.hexie.track.spi.RailwayBackendHost;
import willow.train.hexie.track.spi.SignalAnchorFeed;
import willow.train.hexie.track.spi.StationDirectoryFeed;
import willow.train.hexie.track.spi.TurnoutBackend;
import willow.train.hexie.track.spi.VehicleTrackProfile;

/**
 * Owning runtime instance of a region-paged canonical track network: combines L1 macro topology
 * ({@link RailwayGraph}, {@link EdgeAttributes}, {@link PortalLink}, {@link StationDirectoryFeed},
 * {@link SignalAnchor}), L0 paged geometry ({@link ArcLengthTable.Cache} + O(1) spatial chunk index),
 * {@link RailwayBackendHost}, and {@link RegionPatch} listeners.
 * Thread-affinity: use on the owning level's tick thread.
 */
public final class TrackNetwork implements ExternalTrackSink, SignalAnchorFeed, StationDirectoryFeed {
    public static final int DEFAULT_ARC_CACHE_CAPACITY = 4096;
    private static final int MAX_AUTO_ARC_CACHE_CAPACITY = 65536;
    private static final double SPATIAL_BUCKET_MAX_RADIUS = 256.0;

    private final Id dimension;
    private final long networkId;
    private final RailwayGraph graph;
    private final ArcLengthTable.Cache arcCache;
    private final boolean autoGrowArcCache;
    private final Map<Long, EdgeAttributes> edgeAttributes = new HashMap<>();
    private final Map<Long, PortalLink> portalLinks = new LinkedHashMap<>();
    private final Map<Long, SignalAnchor> signalAnchors = new LinkedHashMap<>();
    private final Map<String, StationAnchor> stations = new LinkedHashMap<>();
    private final Map<Long, Set<String>> stationIdsByEdge = new HashMap<>();
    private final Map<String, LineMetadata> lines = new LinkedHashMap<>();
    private final Map<Long, Set<Long>> spatialByChunk = new HashMap<>();
    private final Map<Long, Set<Long>> spatialChunksByEdge = new HashMap<>();
    private final List<Consumer<RegionPatch>> patchListeners = new CopyOnWriteArrayList<>();
    private record BranchCandidate(DirectedEdge edge, double dot, double lat, double absLat) {}

    private record CachedBranchNode(long exitNode, BranchCandidate[] candidates) {}

    private final Map<DirectedEdge, CachedBranchNode> directedBranchCache = new HashMap<>();
    private long directedBranchCacheRevision = Long.MIN_VALUE;
    private RailwayBackendHost backendHost = RailwayBackendHost.MINIMAL;
    private long topologyRevision = 1L;
    private long connectionRevision = 1L;
    private long geometryRevision = 1L;
    private long l1MapRevision = 1L;
    private List<L1EdgeSummary> l1Edges;
    private L1Changes l1Changes;


    public TrackNetwork(Id dimension, long networkId) {
        this(dimension, networkId, DEFAULT_ARC_CACHE_CAPACITY, true);
    }

    public TrackNetwork(Id dimension, long networkId, int arcCacheCapacity) {
        this(dimension, networkId, arcCacheCapacity, false);
    }

    private TrackNetwork(Id dimension, long networkId, int arcCacheCapacity, boolean autoGrowArcCache) {
        this.dimension = Objects.requireNonNull(dimension, "dimension");
        this.networkId = networkId;
        this.graph = new RailwayGraph(dimension, networkId);
        this.arcCache = new ArcLengthTable.Cache(arcCacheCapacity);
        this.autoGrowArcCache = autoGrowArcCache;
    }

    public Id dimension() { return dimension; }
    public long networkId() { return networkId; }
    public RailwayGraph graph() { return graph; }
    public ArcLengthTable.Cache arcCache() { return arcCache; }
    public long topologyRevision() { return topologyRevision; }

    /** Track geometry, connectivity and routing rules, independent of directory edits. */
    public long connectionRevision() { return connectionRevision; }
    public long geometryRevision() { return geometryRevision; }

    /** Static track, connectivity and directory revisions, excluding moving trains. */
    public long l1MapRevision() { return l1MapRevision; }

    /** Allocated only while this dimension has map subscribers. */
    public static final class L1Changes {
        private final Set<Long> edges = new LinkedHashSet<>();
        private boolean stations;
        private boolean lines;
        private boolean portals;
        private boolean full;

        public Set<Long> edges() { return Collections.unmodifiableSet(edges); }
        public boolean stations() { return stations; }
        public boolean lines() { return lines; }
        public boolean portals() { return portals; }
        public boolean full() { return full; }

        public void clear() {
            edges.clear();
            stations = lines = portals = full = false;
        }
    }

    public L1Changes watchL1Map() {
        if (l1Changes == null) l1Changes = new L1Changes();
        return l1Changes;
    }

    public void releaseL1Map() {
        l1Changes = null;
        l1Edges = null;
    }

    private void mapEdgeEdited(long id) {
        l1Changes.edges.add(id);
        if (!graph.hasEdge(id)) return;
        EdgeGeometry edge = graph.geometry(id);
        for (DirectedEdge exit : graph.exitsFrom(edge.fromNode())) l1Changes.edges.add(exit.edgeId());
        for (DirectedEdge exit : graph.exitsFrom(edge.toNode())) l1Changes.edges.add(exit.edgeId());
    }

    public void sourceConnectionsChanged(Collection<Long> affectedEdges) {
        if (l1Changes != null) affectedEdges.forEach(this::mapEdgeEdited);
        mapEdgesChanged();
    }

    private void mapEdgesChanged() {
        l1Edges = null;
        invalidateConnections();
        l1MapRevision = topologyRevision;
    }

    /** An external graph can split or reconnect without moving either rail. */
    public void invalidateConnections() {
        connectionRevision = ++topologyRevision;
    }

    /** Check an existing route without selecting or throwing a turnout under a train. */
    public boolean isConnected(DirectedEdge incoming, DirectedEdge outgoing) {
        return joined(incoming, outgoing, false);
    }

    /** A reserved approach must still follow a selected turnout. Wheels already on the joint only need continuity. */
    public boolean canContinue(DirectedEdge incoming, DirectedEdge outgoing) {
        return edgeAttributes(outgoing.edgeId()).allowsDirection(outgoing.direction())
                && joined(incoming, outgoing, true);
    }

    private boolean joined(DirectedEdge incoming, DirectedEdge outgoing, boolean checkTurnout) {
        if (!hasEdge(incoming.edgeId()) || !hasEdge(outgoing.edgeId())) return false;
        EdgeGeometry in = graph.geometry(incoming.edgeId());
        EdgeGeometry out = graph.geometry(outgoing.edgeId());
        long exit = incoming.direction() == Direction.FORWARD ? in.toNode() : in.fromNode();
        long entry = outgoing.direction() == Direction.FORWARD ? out.fromNode() : out.toNode();
        if (exit != entry || !meets(in, incoming, out, outgoing)) return false;
        TurnoutBackend backend = backendHost.turnoutBackend().orElse(null);
        if (backend == null) return incoming.edgeId() != outgoing.edgeId();
        if (!checkTurnout) return backend.isConnected(exit, incoming, outgoing);
        if (!backend.isTurnAllowed(exit, incoming, outgoing)) return false;
        if (graph.exitCount(exit) <= 2) return true;
        var turnout = backend.queryTurnout(exit).orElse(null);
        if (turnout == null) return true;
        DirectedEdge active = turnout.activeBranchByIncoming().get(incoming);
        return active == null || active.equals(outgoing);
    }

    // A backend can retain a shared node ID after editing the position of just one endpoint.
    // Stop at the gap during branch selection, before building a disconnected TrackRoute.
    private static boolean meets(EdgeGeometry in, DirectedEdge incoming,
                                 EdgeGeometry out, DirectedEdge outgoing) {
        Point3 a = in.samples().get(incoming.direction() == Direction.FORWARD ? in.samples().size() - 1 : 0);
        Point3 b = out.samples().get(outgoing.direction() == Direction.FORWARD ? 0 : out.samples().size() - 1);
        double dx = b.x() - a.x();
        double dy = b.y() - a.y();
        double dz = b.z() - a.z();
        return dx * dx + dy * dy + dz * dz <= TrackRoute.TOLERANCE * TrackRoute.TOLERANCE;
    }

    /** Raises the underlying L0 arc-length LRU cache high-water capacity to at least {@code minCapacity}. */
    public void ensureArcCacheCapacity(int minCapacity) {
        arcCache.ensureCapacity(minCapacity);
    }

    public RailwayBackendHost backendHost() {
        return backendHost;
    }

    public void setBackendHost(RailwayBackendHost backendHost) {
        if (this.backendHost == backendHost) return;
        this.backendHost = Objects.requireNonNull(backendHost, "backendHost");
        if (l1Changes != null) l1Changes.full = true;
        mapEdgesChanged();
    }

    public void addPatchListener(Consumer<RegionPatch> listener) {
        patchListeners.add(Objects.requireNonNull(listener, "listener"));
    }

    public void removePatchListener(Consumer<RegionPatch> listener) {
        patchListeners.remove(listener);
    }

    @Override
    public RegionKey region(long chunkKey) {
        return graph.region(chunkKey);
    }

    @Override
    public void addEdge(RailwayGraph.TrackEdge edge) {
        graph.addEdge(edge);
        if (l1Changes != null) mapEdgeEdited(edge.geometry().edgeId());
        indexSpatialEdge(graph.geometry(edge.geometry().edgeId()));
        maybeGrowArcCache();
        mapEdgesChanged();
        geometryRevision = connectionRevision;
    }

    @Override
    public void loadPage(RegionKey region, long revision, List<BoundaryPort> boundary) {
        graph.loadPage(region, revision, boundary);
        invalidateConnections();
    }

    @Override
    public void setAvailability(RegionKey region, EndState availability) {
        graph.setAvailability(region, availability);
    }

    @Override
    public void locateSwitch(long nodeId, RegionKey region) {
        graph.locateSwitch(nodeId, region);
    }

    @Override
    public List<RegionPatch> editChunk(long chunkKey, Collection<RailwayGraph.TrackEdge> replacements,
                                       Set<Long> removed, Map<RegionKey, List<BoundaryPort>> boundaries) {
        if (l1Changes != null) {
            if (removed != null) removed.forEach(this::mapEdgeEdited);
            if (replacements != null) {
                for (var edge : replacements) mapEdgeEdited(edge.geometry().edgeId());
            }
        }
        List<RegionPatch> patches = graph.editChunk(chunkKey, replacements, removed, boundaries);
        if (removed != null) {
            for (Long removedId : removed) {
                if (!graph.hasEdge(removedId)) {
                    unindexSpatialEdge(removedId);
                    edgeAttributes.remove(removedId);
                }
            }
        }
        if (replacements != null) {
            for (RailwayGraph.TrackEdge replacement : replacements) {
                long id = replacement.geometry().edgeId();
                if (graph.hasEdge(id)) {
                    indexSpatialEdge(graph.geometry(id));
                    if (l1Changes != null) mapEdgeEdited(id);
                }
            }
        }
        maybeGrowArcCache();
        mapEdgesChanged();
        geometryRevision = connectionRevision;
        for (RegionPatch patch : patches) {
            for (Consumer<RegionPatch> listener : patchListeners) {
                listener.accept(patch);
            }
        }
        return patches;
    }

    @Override
    public EdgeGeometry measureEdge(long edgeId, long fromNode, long toNode, long revision, TrackGeometry geometry) {
        return new EdgeGeometry(edgeId, fromNode, toNode, revision, GraphTrackGeometry.centreline(geometry));
    }

    @Override
    public void setEdgeAttributes(long edgeId, EdgeAttributes attributes) {
        EdgeAttributes next = attributes == null ? EdgeAttributes.DEFAULT : attributes;
        if (next.equals(edgeAttributes(edgeId))) return;
        if (l1Changes != null) mapEdgeEdited(edgeId);
        if (EdgeAttributes.DEFAULT.equals(next)) edgeAttributes.remove(edgeId);
        else edgeAttributes.put(edgeId, next);
        mapEdgesChanged();
    }

    @Override
    public EdgeAttributes edgeAttributes(long edgeId) {
        return edgeAttributes.getOrDefault(edgeId, EdgeAttributes.DEFAULT);
    }

    @Override
    public void addPortalLink(PortalLink link) {
        Objects.requireNonNull(link, "link");
        if (!link.equals(portalLinks.put(link.portalId(), link))) portalsChanged();
    }

    @Override
    public void removePortalLink(long portalId) {
        if (portalLinks.remove(portalId) != null) portalsChanged();
    }

    private void portalsChanged() {
        if (l1Changes != null) l1Changes.portals = true;
        invalidateConnections();
        l1MapRevision = topologyRevision;
    }

    @Override
    public Collection<PortalLink> portalLinks() {
        return Collections.unmodifiableCollection(portalLinks.values());
    }

    /** Samples and cant share the immutable graph geometry, without warming the train arc cache. */
    public record L1EdgeSummary(
            long edgeId, long fromNode, long toNode, double lengthM, Point3 startPos, Point3 endPos,
            EdgeAttributes attributes, List<Point3> samples, List<Float> rollRad,
            List<DirectedEdge> forwardExits, List<DirectedEdge> backwardExits, UUID physicalGraph) {
        public L1EdgeSummary {
            samples = List.copyOf(samples);
            rollRad = List.copyOf(rollRad);
            forwardExits = List.copyOf(forwardExits);
            backwardExits = List.copyOf(backwardExits);
        }

        public L1EdgeSummary(long edgeId, long fromNode, long toNode, double lengthM,
                             Point3 startPos, Point3 endPos, EdgeAttributes attributes) {
            this(edgeId, fromNode, toNode, lengthM, startPos, endPos, attributes,
                    List.of(startPos, endPos), List.of(), List.of(), List.of(), null);
        }
    }

    public List<L1EdgeSummary> l1TopologySummary() {
        if (l1Edges == null) {
            List<L1EdgeSummary> summaries = new ArrayList<>(graph.edgeCount());
            for (long id : graph.allEdgeIds()) summaries.add(l1EdgeSummary(id));
            l1Edges = List.copyOf(summaries);
        }
        return l1Edges;
    }

    public L1EdgeSummary l1EdgeSummary(long id) {
        EdgeGeometry geom = graph.geometry(id);
        List<Point3> samples = geom.samples();
        UUID owner = backendHost.turnoutBackend().flatMap(backend -> backend.physicalGraph(id)).orElse(null);
        return new L1EdgeSummary(id, geom.fromNode(), geom.toNode(), polylineLength(samples),
                samples.get(0), samples.get(samples.size() - 1), edgeAttributes(id), samples, geom.rollRad(),
                mapExits(new DirectedEdge(id, Direction.FORWARD), geom.toNode()),
                mapExits(new DirectedEdge(id, Direction.BACKWARD), geom.fromNode()), owner);
    }

    private List<DirectedEdge> mapExits(DirectedEdge incoming, long node) {
        if (!edgeAttributes(incoming.edgeId()).allowsDirection(incoming.direction())) return List.of();
        List<DirectedEdge> exits = new ArrayList<>();
        for (DirectedEdge exit : graph.exitsFrom(node)) {
            if (edgeAttributes(exit.edgeId()).allowsDirection(exit.direction()) && isConnected(incoming, exit)) {
                exits.add(exit);
            }
        }
        return exits;
    }

    private static double polylineLength(List<Point3> samples) {
        double total = 0.0;
        for (int i = 1; i < samples.size(); i++) {
            Point3 a = samples.get(i - 1);
            Point3 b = samples.get(i);
            total += Math.hypot(Math.hypot(b.x() - a.x(), b.y() - a.y()), b.z() - a.z());
        }
        return total;
    }

    private void maybeGrowArcCache() {
        if (!autoGrowArcCache) return;
        int count = graph.edgeCount();
        int cap = arcCache.capacity();
        if (count > cap && cap < MAX_AUTO_ARC_CACHE_CAPACITY) {
            int nextCap = Math.min(MAX_AUTO_ARC_CACHE_CAPACITY, Math.max(count, cap * 2));
            arcCache.ensureCapacity(nextCap);
        }
    }

    /** Chunks crossed by the sampled polyline, in traversal order starting at the first sample. */
    public static Set<Long> collectEdgeChunks(EdgeGeometry geometry) {
        Set<Long> chunks = new LinkedHashSet<>();
        List<Point3> samples = geometry.samples();
        for (int i = 1; i < samples.size(); i++) {
            collectSegmentChunks(samples.get(i - 1), samples.get(i), chunks);
        }
        return chunks;
    }

    private void indexSpatialEdge(EdgeGeometry geometry) {
        long edgeId = geometry.edgeId();
        unindexSpatialEdge(edgeId);
        Set<Long> chunks = collectEdgeChunks(geometry);
        spatialChunksByEdge.put(edgeId, chunks);
        for (long chunkKey : chunks) {
            spatialByChunk.computeIfAbsent(chunkKey, ignored -> new LinkedHashSet<>()).add(edgeId);
        }
    }

    private void unindexSpatialEdge(long edgeId) {
        Set<Long> oldChunks = spatialChunksByEdge.remove(edgeId);
        if (oldChunks == null) return;
        for (long chunkKey : oldChunks) {
            Set<Long> bucket = spatialByChunk.get(chunkKey);
            if (bucket != null) {
                bucket.remove(edgeId);
                if (bucket.isEmpty()) {
                    spatialByChunk.remove(chunkKey);
                }
            }
        }
    }

    private static void collectSegmentChunks(Point3 a, Point3 b, Set<Long> outChunks) {
        double x0 = a.x();
        double z0 = a.z();
        double x1 = b.x();
        double z1 = b.z();
        int cx = (int) Math.floor(x0 / 16.0);
        int cz = (int) Math.floor(z0 / 16.0);
        int cx1 = (int) Math.floor(x1 / 16.0);
        int cz1 = (int) Math.floor(z1 / 16.0);
        outChunks.add(RegionKey.chunkKey(cx, cz));
        if (cx == cx1 && cz == cz1) {
            return;
        }
        if (cx == cx1) {
            int step = cz1 > cz ? 1 : -1;
            while (cz != cz1) {
                cz += step;
                outChunks.add(RegionKey.chunkKey(cx, cz));
            }
            return;
        }
        if (cz == cz1) {
            int step = cx1 > cx ? 1 : -1;
            while (cx != cx1) {
                cx += step;
                outChunks.add(RegionKey.chunkKey(cx, cz));
            }
            return;
        }
        double dx = x1 - x0;
        double dz = z1 - z0;
        int stepX = dx > 0.0 ? 1 : -1;
        int stepZ = dz > 0.0 ? 1 : -1;
        double nextBoundX = (cx + (stepX > 0 ? 1 : 0)) * 16.0;
        double nextBoundZ = (cz + (stepZ > 0 ? 1 : 0)) * 16.0;
        double tMaxX = (nextBoundX - x0) / dx;
        double tMaxZ = (nextBoundZ - z0) / dz;
        double tDeltaX = 16.0 / Math.abs(dx);
        double tDeltaZ = 16.0 / Math.abs(dz);
        int maxSteps = Math.abs(cx1 - cx) + Math.abs(cz1 - cz) + 2;
        for (int step = 0; step < maxSteps && (cx != cx1 || cz != cz1); step++) {
            if (cx == cx1) {
                cz += stepZ;
            } else if (cz == cz1) {
                cx += stepX;
            } else if (tMaxX < tMaxZ) {
                cx += stepX;
                tMaxX += tDeltaX;
            } else if (tMaxZ < tMaxX) {
                cz += stepZ;
                tMaxZ += tDeltaZ;
            } else {
                outChunks.add(RegionKey.chunkKey(cx + stepX, cz));
                outChunks.add(RegionKey.chunkKey(cx, cz + stepZ));
                cx += stepX;
                cz += stepZ;
                tMaxX += tDeltaX;
                tMaxZ += tDeltaZ;
            }
            outChunks.add(RegionKey.chunkKey(cx, cz));
        }
        outChunks.add(RegionKey.chunkKey(cx1, cz1));
    }

    public RegionSnapshot snapshot(RegionKey region) {
        return graph.snapshot(region);
    }

    public boolean hasEdge(long edgeId) {
        return graph.hasEdge(edgeId);
    }

    public EndState endState(DirectedEdge incoming) {
        return graph.endState(incoming);
    }

    public GraphTrackGeometry arcLength(long edgeId) {
        return new GraphTrackGeometry(arcCache.get(graph.geometry(edgeId)));
    }

    /** Result of walking connected edges around an anchor edge in this network. */
    public record ConnectedRoute(TrackRoute route, List<DirectedEdge> edges, double anchorRouteDistanceM) {}

    /** Closest projection of a world point onto a directed edge in this network. */
    public record NearestEdge(DirectedEdge edge, double arcOffsetMeters, double distanceMeters) {}

    /**
     * Heading-aware closest projection of a world point onto a directed edge in this network.
     *
     * <p>When {@link #directedEdge()} has {@link Direction#BACKWARD}, {@link #distanceAlongEdge()} is
     * measured along the reversed traversal direction ({@code edgeLength - forwardArcOffset}) and
     * {@link #tangent()} is unit-length pointing along the chosen traversal direction.
     */
    public record NearestEdgeHit(
            DirectedEdge directedEdge,
            double distanceAlongEdge,
            Point3 pointOnTrack,
            Point3 tangent,
            double perpendicularDist) {
        public NearestEdgeHit {
            Objects.requireNonNull(directedEdge, "directedEdge");
            Objects.requireNonNull(pointOnTrack, "pointOnTrack");
            Objects.requireNonNull(tangent, "tangent");
            if (!Double.isFinite(distanceAlongEdge) || distanceAlongEdge < 0.0) {
                throw new IllegalArgumentException("distanceAlongEdge must be finite and non-negative");
            }
            if (!Double.isFinite(perpendicularDist) || perpendicularDist < 0.0) {
                throw new IllegalArgumentException("perpendicularDist must be finite and non-negative");
            }
        }

        /** Compact projection view compatible with {@link NearestEdge} callers. */
        public NearestEdge toNearestEdge() {
            return new NearestEdge(directedEdge, distanceAlongEdge, perpendicularDist);
        }
    }

    public Set<Long> allEdgeIds() {
        return graph.allEdgeIds();
    }

    /**
     * Picks the smoothest forward continuation edge exiting the end node of {@code incoming}
     * (excluding immediate U-turn {@code incoming.reverse()} and acute turnbacks with dot &lt; 0.15).
     * Consults any {@link TurnoutBackend} configured on {@link #backendHost()}.
     */
    public Optional<DirectedEdge> nextContinuation(DirectedEdge incoming) {
        return nextContinuation(incoming, null, backendHost.turnoutBackend().orElse(null));
    }

    /** Gauge/electrification-aware continuation using any {@link TurnoutBackend} on {@link #backendHost()}. */
    public Optional<DirectedEdge> nextContinuation(DirectedEdge incoming, VehicleTrackProfile profile) {
        return nextContinuation(incoming, profile, backendHost.turnoutBackend().orElse(null));
    }

    /**
     * Picks the next forward continuation edge exiting the end node of {@code incoming},
     * honoring explicit {@link TurnoutBackend} routing state, {@link EdgeAttributes.TravelRule},
     * and {@link VehicleTrackProfile} compatibility.
     */
    public Optional<DirectedEdge> nextContinuation(
            DirectedEdge incoming,
            VehicleTrackProfile profile,
            TurnoutBackend turnoutBackend) {
        return nextContinuationInternal(incoming, profile, turnoutBackend, false, 0);
    }

    /** Convenience overload picking the next forward continuation edge using the host's active turnout backend. */
    public Optional<DirectedEdge> nextContinuation(DirectedEdge incoming, int manualSteer) {
        return nextContinuationInternal(incoming, null, backendHost.turnoutBackend().orElse(null), false, manualSteer);
    }

    /**
     * Picks the next forward continuation edge exiting the end node of {@code incoming},
     * optionally honoring manual cab turnout steering ({@code manualSteer < 0} = leftmost branch,
     * {@code manualSteer > 0} = rightmost branch, {@code 0} = straightest branch).
     */
    public Optional<DirectedEdge> nextContinuation(
            DirectedEdge incoming,
            VehicleTrackProfile profile,
            TurnoutBackend turnoutBackend,
            int manualSteer) {
        return nextContinuationInternal(incoming, profile, turnoutBackend, false, manualSteer);
    }

    private CachedBranchNode resolveCachedBranchNode(DirectedEdge incoming) {
        if (directedBranchCacheRevision != geometryRevision) {
            directedBranchCache.clear();
            directedBranchCacheRevision = geometryRevision;
        }
        CachedBranchNode cached = directedBranchCache.get(incoming);
        if (cached != null) {
            return cached;
        }
        EdgeGeometry inGeom = graph.geometry(incoming.edgeId());
        long exitNode = incoming.direction() == Direction.FORWARD ? inGeom.toNode() : inGeom.fromNode();
        Set<DirectedEdge> candidates = graph.exitsFrom(exitNode);
        if (candidates.isEmpty()) {
            CachedBranchNode empty = new CachedBranchNode(exitNode, EMPTY_BRANCH_CANDIDATES);
            directedBranchCache.put(incoming, empty);
            return empty;
        }
        DirectedEdge reverseSelf = incoming.reverse();
        GraphTrackGeometry inTrack = arcLength(incoming.edgeId());
        TrackGeometry.Vector inTan = incoming.direction() == Direction.FORWARD
                ? inTrack.sample(1.0).tangent()
                : inTrack.sample(0.0).tangent().scale(-1.0);
        double inH = Math.hypot(inTan.x(), inTan.z());
        double ix = inH > 1e-6 ? inTan.x() / inH : 0.0;
        double iz = inH > 1e-6 ? inTan.z() / inH : -1.0;

        List<BranchCandidate> list = null;
        for (DirectedEdge cand : candidates) {
            if (cand.equals(reverseSelf) || !graph.hasEdge(cand.edgeId())) continue;
            if (!meets(inGeom, incoming, graph.geometry(cand.edgeId()), cand)) continue;
            GraphTrackGeometry cTrack = arcLength(cand.edgeId());
            TrackGeometry.Vector cTan = cand.direction() == Direction.FORWARD
                    ? cTrack.sample(0.0).tangent()
                    : cTrack.sample(1.0).tangent().scale(-1.0);
            double dot = inTan.x() * cTan.x() + inTan.y() * cTan.y() + inTan.z() * cTan.z();
            if (dot <= 0.15) continue;

            // Measure chord direction ~16m into the candidate branch (falling back to full-edge chord
            // if nearly collinear) so tangent-continuous Bezier/spline turnouts separate cleanly.
            double len = Math.max(cTrack.length(), 1e-3);
            double lat = lateralDeflection(cTrack, cand.direction(), Math.min(1.0, 16.0 / len), ix, iz, cTan);
            if (Math.abs(lat) < 1e-4 && len > 16.0) {
                lat = lateralDeflection(cTrack, cand.direction(), 1.0, ix, iz, cTan);
            }
            if (list == null) list = new ArrayList<>(Math.min(4, candidates.size()));
            list.add(new BranchCandidate(cand, dot, lat, Math.abs(lat)));
        }
        BranchCandidate[] arr = (list == null || list.isEmpty())
                ? EMPTY_BRANCH_CANDIDATES
                : list.toArray(BranchCandidate[]::new);
        CachedBranchNode built = new CachedBranchNode(exitNode, arr);
        directedBranchCache.put(incoming, built);
        return built;
    }

    private static final BranchCandidate[] EMPTY_BRANCH_CANDIDATES = new BranchCandidate[0];

    private Optional<DirectedEdge> nextContinuationInternal(
            DirectedEdge incoming,
            VehicleTrackProfile profile,
            TurnoutBackend turnoutBackend,
            boolean checkReverseTravelRule,
            int manualSteer) {
        return nextContinuationInternal(incoming, profile, turnoutBackend, checkReverseTravelRule, manualSteer, null);
    }

    private Optional<DirectedEdge> nextContinuationInternal(
            DirectedEdge incoming,
            VehicleTrackProfile profile,
            TurnoutBackend turnoutBackend,
            boolean checkReverseTravelRule,
            int manualSteer,
            DirectedEdge preferred) {
        if (incoming == null || !graph.hasEdge(incoming.edgeId())) return Optional.empty();
        CachedBranchNode node = resolveCachedBranchNode(incoming);
        long exitNode = node.exitNode();
        DirectedEdge reverseSelf = incoming.reverse();

        if (turnoutBackend != null) {
            Optional<TurnoutBackend.TurnoutState> turnoutState = turnoutBackend.queryTurnout(exitNode);
            if (turnoutState.isPresent()) {
                DirectedEdge activeBranch = turnoutState.get().activeBranchByIncoming().get(incoming);
                if (activeBranch != null) {
                    Set<DirectedEdge> candidates = graph.exitsFrom(exitNode);
                    if (!activeBranch.equals(reverseSelf)
                            && candidates.contains(activeBranch)
                            && graph.hasEdge(activeBranch.edgeId())
                            && meets(graph.geometry(incoming.edgeId()), incoming,
                                     graph.geometry(activeBranch.edgeId()), activeBranch)
                            && allowedTurn(turnoutBackend, exitNode, incoming, activeBranch, checkReverseTravelRule)
                            && isEdgeCompatible(activeBranch, profile, checkReverseTravelRule)) {
                        return Optional.of(activeBranch);
                    }
                    return Optional.empty();
                }
            }
        }

        BranchCandidate[] arr = node.candidates();
        if (arr.length == 0) return Optional.empty();
        if (arr.length == 1) {
            DirectedEdge only = arr[0].edge();
            if ((turnoutBackend == null || allowedTurn(turnoutBackend, exitNode, incoming, only, checkReverseTravelRule))
                    && isEdgeCompatible(only, profile, checkReverseTravelRule)) {
                return Optional.of(only);
            }
            return Optional.empty();
        }

        DirectedEdge best = null;
        double bestDot = 0.15;
        double bestSteerScore = Double.NEGATIVE_INFINITY;
        double bestAbsLat = Double.POSITIVE_INFINITY;
        for (int i = 0; i < arr.length; i++) {
            BranchCandidate bc = arr[i];
            DirectedEdge cand = bc.edge();
            if (turnoutBackend != null && !allowedTurn(turnoutBackend, exitNode, incoming, cand, checkReverseTravelRule)) continue;
            if (!isEdgeCompatible(cand, profile, checkReverseTravelRule)) continue;
            if (cand.equals(preferred)) return Optional.of(cand);

            double dot = bc.dot();
            if (manualSteer != 0) {
                double score = manualSteer > 0 ? bc.lat() : -bc.lat();
                if (best == null
                        || score > bestSteerScore + 1e-6
                        || (Math.abs(score - bestSteerScore) <= 1e-6
                                && (dot > bestDot || (dot == bestDot && isEarlierEdge(cand, best))))) {
                    bestSteerScore = score;
                    bestDot = dot;
                    best = cand;
                }
            } else {
                // Straight (manualSteer == 0): prefer the branch with smallest lateral deflection |lat|
                // so straight track ALWAYS beats a tangent-continuous diverging curve at Create turnouts!
                double absLat = bc.absLat();
                if (best == null
                        || absLat < bestAbsLat - 1e-5
                        || (Math.abs(absLat - bestAbsLat) <= 1e-5
                                && (dot > bestDot + 1e-6
                                        || (Math.abs(dot - bestDot) <= 1e-6 && isEarlierEdge(cand, best))))) {
                    bestAbsLat = absLat;
                    bestDot = dot;
                    best = cand;
                }
            }
        }
        return Optional.ofNullable(best);
    }

    private static double lateralDeflection(
            GraphTrackGeometry cTrack,
            Direction dir,
            double probeDelta,
            double ix,
            double iz,
            TrackGeometry.Vector cTan) {
        TrackGeometry.Vector pStart;
        TrackGeometry.Vector pProbe;
        if (dir == Direction.FORWARD) {
            pStart = cTrack.sample(0.0).position();
            pProbe = cTrack.sample(probeDelta).position();
        } else {
            pStart = cTrack.sample(1.0).position();
            pProbe = cTrack.sample(Math.max(0.0, 1.0 - probeDelta)).position();
        }
        double dx = pProbe.x() - pStart.x();
        double dz = pProbe.z() - pStart.z();
        double dH = Math.hypot(dx, dz);
        if (dH > 1e-5) {
            dx /= dH;
            dz /= dH;
        } else {
            double cH = Math.hypot(cTan.x(), cTan.z());
            dx = cH > 1e-6 ? cTan.x() / cH : 0.0;
            dz = cH > 1e-6 ? cTan.z() / cH : 0.0;
        }
        // Right-handed XZ plane (+X east, +Z south, +Y up): right vector is (-iz, ix).
        // lat > 0 is right (+1), lat < 0 is left (-1), lat == 0 is straight.
        return -iz * dx + ix * dz;
    }

    private static boolean allowedTurn(TurnoutBackend backend, long node, DirectedEdge incoming,
                                       DirectedEdge outgoing, boolean prepend) {
        return prepend ? backend.isTurnAllowed(node, outgoing.reverse(), incoming.reverse())
                : backend.isTurnAllowed(node, incoming, outgoing);
    }

    private boolean isEdgeCompatible(
            DirectedEdge candidate,
            VehicleTrackProfile profile,
            boolean checkReverseTravelRule) {
        EdgeAttributes attrs = edgeAttributes(candidate.edgeId());
        Direction effectiveDir = checkReverseTravelRule ? candidate.direction().opposite() : candidate.direction();
        if (!attrs.allowsDirection(effectiveDir)) {
            return false;
        }
        return profile == null || profile.supports(attrs);
    }

    private static boolean isEarlierEdge(DirectedEdge a, DirectedEdge b) {
        int cmp = Long.compare(a.edgeId(), b.edgeId());
        return cmp < 0 || (cmp == 0 && a.direction().ordinal() < b.direction().ordinal());
    }

    /** Walks up to {@code maxMeters} forward from {@code fromEdge} along smooth connected continuations. */
    public List<DirectedEdge> walkForward(DirectedEdge fromEdge, double maxMeters, Set<Long> blockedEdgeIds) {
        return walkForward(fromEdge, maxMeters, blockedEdgeIds, null, backendHost.turnoutBackend().orElse(null), 0);
    }

    /** Walks up to {@code maxMeters} forward from {@code fromEdge}, honoring manual turnout steering ({@code -1/0/+1}). */
    public List<DirectedEdge> walkForward(
            DirectedEdge fromEdge, double maxMeters, Set<Long> blockedEdgeIds, int manualSteer) {
        return walkForward(fromEdge, maxMeters, blockedEdgeIds, null, backendHost.turnoutBackend().orElse(null), manualSteer);
    }

    /** Walk connected continuations under the supplied vehicle profile and turnout backend. */
    public List<DirectedEdge> walkForward(
            DirectedEdge fromEdge,
            double maxMeters,
            Set<Long> blockedEdgeIds,
            VehicleTrackProfile profile,
            TurnoutBackend turnoutBackend) {
        return walkForward(fromEdge, maxMeters, blockedEdgeIds, profile, turnoutBackend, 0);
    }

    /**
     * Walks up to {@code maxMeters} forward from {@code fromEdge} along connected continuations,
     * allowing closed loops to wrap while traversal still advances toward {@code maxMeters},
     * with optional explicit {@code blockedEdgeIds}, vehicle profile, turnout backend, and manual steering.
     */
    public List<DirectedEdge> walkForward(
            DirectedEdge fromEdge,
            double maxMeters,
            Set<Long> blockedEdgeIds,
            VehicleTrackProfile profile,
            TurnoutBackend turnoutBackend,
            int manualSteer) {
        return walk(fromEdge, maxMeters, blockedEdgeIds, profile, turnoutBackend, manualSteer, List.of(), false);
    }

    /**
     * Plans may contain just the chosen exits of successive junctions. Walk the intervening
     * track normally. Manual steering overrides the plan, and active turnouts and direction
     * restrictions still apply to every choice.
     */
    public List<DirectedEdge> walkForward(
            DirectedEdge fromEdge, double maxMeters, Set<Long> blockedEdgeIds,
            int manualSteer, List<DirectedEdge> plan) {
        return walk(fromEdge, maxMeters, blockedEdgeIds, null, backendHost.turnoutBackend().orElse(null),
                manualSteer, plan, false);
    }

    /**
     * Return the approach to {@code first} in route order, excluding {@code first} itself.
     * Search from its reverse side, but apply travel rules in the resulting route direction.
     */
    public List<DirectedEdge> walkBefore(
            DirectedEdge first, double maxMeters, int manualSteer, List<DirectedEdge> plan) {
        return walk(first, maxMeters, Set.of(), null, backendHost.turnoutBackend().orElse(null),
                manualSteer, plan, true);
    }

    private List<DirectedEdge> walk(
            DirectedEdge fromEdge, double maxMeters, Set<Long> blockedEdgeIds,
            VehicleTrackProfile profile, TurnoutBackend turnoutBackend, int manualSteer,
            List<DirectedEdge> plan, boolean prepend) {
        List<DirectedEdge> out = new ArrayList<>();
        if (fromEdge == null || !graph.hasEdge(fromEdge.edgeId()) || !Double.isFinite(maxMeters) || maxMeters <= 0.0) {
            return out;
        }
        boolean hasBlocked = blockedEdgeIds != null && !blockedEdgeIds.isEmpty();
        if (manualSteer != 0 || plan == null) plan = List.of();
        DirectedEdge cur = prepend ? fromEdge.reverse() : fromEdge;
        int steer = prepend ? -Integer.signum(manualSteer) : manualSteer;
        int planIndex = plan.indexOf(cur) + 1;
        double acc = 0.0;
        // Check repeated laps without keeping a visited set or imposing a segment limit on long lines.
        DirectedEdge checkpoint = cur;
        int checkpointSize = 0;
        int checkpointPlan = planIndex;
        double checkpointMeters = 0.0;
        while (acc < maxMeters) {
            int choice = plannedExit(cur, plan, planIndex);
            DirectedEdge preferred = choice < 0 ? null : plan.get(choice);
            DirectedEdge next = nextContinuationInternal(
                    cur, profile, turnoutBackend, prepend, steer, preferred).orElse(null);
            if (next == null || (hasBlocked && blockedEdgeIds.contains(next.edgeId()))) break;
            double edgeLen = arcLength(next.edgeId()).length();
            if (!Double.isFinite(edgeLen) || edgeLen <= 1e-9 || acc + edgeLen <= acc) break;
            if (next.equals(preferred)) planIndex = choice + 1;
            else if (planIndex < plan.size() && next.equals(plan.get(planIndex))) planIndex++;
            out.add(prepend ? next.reverse() : next);
            acc += edgeLen;
            cur = next;
            int steps = out.size();
            if (cur.equals(checkpoint) && planIndex == checkpointPlan && acc < maxMeters) {
                // A near-zero loop with an extreme lookahead may need more route segments than
                // can be materialised. Keep the complete lap in that degenerate case.
                double remaining = (maxMeters - acc) / (acc - checkpointMeters) * (steps - checkpointSize);
                if (remaining + steps > Integer.MAX_VALUE
                        || (remaining + steps) * 64 > Runtime.getRuntime().maxMemory() / 8) break;
            }
            if ((steps & (steps - 1)) == 0) {
                checkpoint = cur;
                checkpointSize = steps;
                checkpointPlan = planIndex;
                checkpointMeters = acc;
            }
        }
        if (prepend) Collections.reverse(out);
        return out;
    }

    private int plannedExit(DirectedEdge from, List<DirectedEdge> plan, int start) {
        if (start >= plan.size()) return -1;
        CachedBranchNode node = resolveCachedBranchNode(from);
        if (node.candidates().length <= 1) return -1;
        Set<DirectedEdge> exits = graph.exitsFrom(node.exitNode());
        DirectedEdge reverse = from.reverse();
        for (int i = start; i < plan.size(); i++) {
            DirectedEdge edge = plan.get(i);
            if (exits.contains(edge) && !edge.equals(reverse)) return i;
        }
        return -1;
    }

    /**
     * Builds a connected {@link TrackRoute} spanning backward and forward from {@code anchorEdge}
     * through {@link RailwayGraph} junctions, returning the exact route distance of {@code anchorArcOffsetMeters}.
     */
    public ConnectedRoute buildConnectedRoute(DirectedEdge anchorEdge, double anchorArcOffsetMeters,
                                              double minBackwardMeters, double minForwardMeters) {
        return buildConnectedRoute(
                anchorEdge,
                anchorArcOffsetMeters,
                minBackwardMeters,
                minForwardMeters,
                null,
                backendHost.turnoutBackend().orElse(null));
    }

    /**
     * Builds a connected {@link TrackRoute} spanning backward and forward from {@code anchorEdge},
     * allowing closed loops to wrap seamlessly on both sides up to the requested lookahead distances,
     * with optional vehicle profile / turnout backend.
     */
    public ConnectedRoute buildConnectedRoute(
            DirectedEdge anchorEdge,
            double anchorArcOffsetMeters,
            double minBackwardMeters,
            double minForwardMeters,
            VehicleTrackProfile profile,
            TurnoutBackend turnoutBackend) {
        Objects.requireNonNull(anchorEdge, "anchorEdge");
        if (!graph.hasEdge(anchorEdge.edgeId())) {
            throw new IllegalArgumentException("Unknown anchor edge: " + anchorEdge.edgeId());
        }

        // Independent walks allow either side to wrap around a closed loop.
        List<DirectedEdge> before = walk(anchorEdge, minBackwardMeters, Set.of(), profile, turnoutBackend,
                0, List.of(), true);
        List<DirectedEdge> after = walk(anchorEdge, minForwardMeters, Set.of(), profile, turnoutBackend,
                0, List.of(), false);
        List<DirectedEdge> ordered = new ArrayList<>(before.size() + 1 + after.size());
        ordered.addAll(before);
        ordered.add(anchorEdge);
        ordered.addAll(after);

        List<TrackRoute.DirectedSegment> segs = new ArrayList<>(ordered.size());
        for (DirectedEdge de : ordered) {
            segs.add(new TrackRoute.DirectedSegment(arcLength(de.edgeId()), de.direction() == Direction.BACKWARD));
        }
        TrackRoute route = TrackRoute.directed(segs);
        double anchorLen = arcLength(anchorEdge.edgeId()).length();
        double clampedLocal = Math.max(0.0, Math.min(anchorLen, anchorArcOffsetMeters));
        double anchorRouteDist = Math.min(
                route.length(), route.segmentStart(before.size()) + clampedLocal);
        return new ConnectedRoute(route, List.copyOf(ordered), anchorRouteDist);
    }

    /** Chunk broad phase shared by snapping, floating-rail picking and nearest-edge projection. */
    public Collection<Long> edgesNear(Point3 worldPos, double maxDistanceMeters) {
        if (worldPos == null || !(maxDistanceMeters >= 0)) return Set.of();
        if (maxDistanceMeters > SPATIAL_BUCKET_MAX_RADIUS) return graph.allEdgeIds();
        int minCx = (int) Math.floor((worldPos.x() - maxDistanceMeters) / 16.0);
        int maxCx = (int) Math.floor((worldPos.x() + maxDistanceMeters) / 16.0);
        int minCz = (int) Math.floor((worldPos.z() - maxDistanceMeters) / 16.0);
        int maxCz = (int) Math.floor((worldPos.z() + maxDistanceMeters) / 16.0);
        Set<Long> localEdges = new LinkedHashSet<>();
        // A clamped coordinate can equal Integer.MAX_VALUE. Count past it without wrapping.
        for (long cx = minCx; cx <= maxCx; cx++) {
            for (long cz = minCz; cz <= maxCz; cz++) {
                long chunk = RegionKey.chunkKey((int) cx, (int) cz);
                var declared = graph.edgesInChunk(chunk);
                if (!declared.isEmpty()) localEdges.addAll(declared);
                var measured = spatialByChunk.get(chunk);
                if (measured != null) localEdges.addAll(measured);
            }
        }
        return localEdges;
    }

    /**
     * Finds the nearest directed edge and edge-local arc offset to {@code worldPos} within {@code maxDistanceMeters}.
     * Defaults to {@link Direction#FORWARD}; use {@link #findNearestEdge(Point3, Point3, double)} or
     * {@link #findNearestEdge(Point3, double, Point3)} when a preferred travel heading is known.
     */
    public Optional<NearestEdge> findNearestEdge(Point3 worldPos, double maxDistanceMeters) {
        return findNearestEdge(worldPos, (Point3) null, maxDistanceMeters, null)
                .map(NearestEdgeHit::toNearestEdge);
    }

    /** Vehicle-profile-filtered nearest edge convenience overload. */
    public Optional<NearestEdge> findNearestEdge(
            Point3 worldPos, double maxDistanceMeters, VehicleTrackProfile profile) {
        return findNearestEdge(worldPos, (Point3) null, maxDistanceMeters, profile)
                .map(NearestEdgeHit::toNearestEdge);
    }

    /**
     * Heading-aware convenience overload returning {@link NearestEdge}; delegates to
     * {@link #findNearestEdge(Point3, Point3, double)}.
     */
    public Optional<NearestEdge> findNearestEdge(
            Point3 position, double maxRadius, Point3 preferredForward) {
        return findNearestEdge(position, preferredForward, maxRadius, null)
                .map(NearestEdgeHit::toNearestEdge);
    }

    /**
     * Finds the nearest directed edge to {@code worldPos} within {@code maxDistanceMeters}, choosing
     * {@link Direction#FORWARD} when {@code edgeTangent.dot(preferredForwardDir) >= 0} (or when
     * {@code preferredForwardDir} is null/near-zero) and {@link Direction#BACKWARD} otherwise (flipping
     * {@code distanceAlongEdge = edgeLength - forwardArcOffset} and negating the returned unit tangent).
     *
     * <p>Uses O(1) spatial chunk buckets when {@code maxDistanceMeters <= 256.0}.
     */
    public Optional<NearestEdgeHit> findNearestEdge(
            Point3 worldPos, Point3 preferredForwardDir, double maxDistanceMeters) {
        return findNearestEdge(worldPos, preferredForwardDir, maxDistanceMeters, null);
    }

    /**
     * Heading-aware, vehicle-profile-filtered nearest-edge search backed by O(1) spatial chunk buckets
     * when {@code maxDistanceMeters <= 256.0}.
     *
     * <p>Never returns NaN; strictly rejects null/non-finite {@code worldPos} or non-finite/{@code <= 0}
     * {@code maxDistanceMeters}.
     */
    public Optional<NearestEdgeHit> findNearestEdge(
            Point3 worldPos,
            Point3 preferredForwardDir,
            double maxDistanceMeters,
            VehicleTrackProfile profile) {
        return findNearestEdge(worldPos, preferredForwardDir, maxDistanceMeters, profile, id -> true);
    }

    /** Restrict candidates before projection so an unrelated overlapping rail cannot win a tie. */
    public Optional<NearestEdgeHit> findNearestEdge(
            Point3 worldPos, Point3 preferredForwardDir, double maxDistanceMeters,
            VehicleTrackProfile profile, LongPredicate eligible) {
        if (worldPos == null || !Double.isFinite(maxDistanceMeters) || maxDistanceMeters <= 0) return Optional.empty();
        var projection = new TrackProjection(worldPos, preferredForwardDir, maxDistanceMeters);
        for (long id : edgesNear(worldPos, maxDistanceMeters)) {
            if (!eligible.test(id) || !graph.hasEdge(id)) continue;
            if (profile != null && !profile.supports(edgeAttributes(id))) continue;
            projection.include(graph.geometry(id));
        }
        return projection.result(this);
    }

    public RouteSearch search(RouteCursor start, LongPredicate goal, BiPredicate<DirectedEdge, DirectedEdge> allowedTurn) {
        var backend = backendHost.turnoutBackend().orElse(null);
        return new RouteSearch(graph, arcCache, start, goal,
                (in, out) -> searchTurn(in, out, backend) && (allowedTurn == null || allowedTurn.test(in, out)),
                false, null, null);
    }

    // A plan may include a turnback only where the underlying track actually supports one.
    // Rolling forward through a junction still uses the separate continuation rules.
    private boolean searchTurn(DirectedEdge in, DirectedEdge out, TurnoutBackend backend) {
        if (!edgeAttributes(out.edgeId()).allowsDirection(out.direction())) return false;
        var from = graph.geometry(in.edgeId());
        if (!meets(from, in, graph.geometry(out.edgeId()), out)) return false;
        if (backend == null) return in.edgeId() != out.edgeId();
        long node = in.direction() == Direction.FORWARD ? from.toNode() : from.fromNode();
        if (in.edgeId() == out.edgeId() && !backend.isConnected(node, in, out)) return false;
        return backend.isTurnAllowed(node, in, out);
    }

    /** Creates a budgeted resumable weighted A* search honoring vehicle profile and any host turnout backend. */
    public RouteSearch searchWeightedAStar(
            RouteCursor start,
            LongPredicate goal,
            Point3 goalPosition,
            VehicleTrackProfile profile) {
        return searchWeightedAStar(start, goal, goalPosition, profile, null);
    }

    /** Creates a budgeted resumable weighted A* search honoring vehicle gauge/electrification profile and turnout backend. */
    public RouteSearch searchWeightedAStar(
            RouteCursor start,
            LongPredicate goal,
            Point3 goalPosition,
            VehicleTrackProfile profile,
            TurnoutBackend turnoutBackend) {
        TurnoutBackend effectiveTurnout = turnoutBackend != null
                ? turnoutBackend
                : backendHost.turnoutBackend().orElse(null);
        Predicate<Long> edgeFilter = profile == null
                ? id -> true
                : id -> profile.supports(edgeAttributes(id));
        return new RouteSearch(graph, arcCache, start, goal, (in, out) -> searchTurn(in, out, effectiveTurnout),
                true, goalPosition, edgeFilter);
    }

    public SignalPathIndex signalPathIndex(List<DirectedEdge> route, Collection<SignalAnchor> signals, boolean closed) {
        List<SignalPathIndex.Leg> legs = new ArrayList<>(route.size());
        for (DirectedEdge edge : route) {
            legs.add(new SignalPathIndex.Leg(edge, arcCache.get(graph.geometry(edge.edgeId())).lengthM()));
        }
        return new SignalPathIndex(legs, signals, closed);
    }

    public SignalPathIndex signalPathIndex(List<DirectedEdge> route, boolean closed) {
        return signalPathIndex(route, signalAnchors.values(), closed);
    }

    @Override
    public void updateSignalAnchors(Collection<SignalAnchor> anchors) {
        Objects.requireNonNull(anchors, "anchors");
        for (SignalAnchor anchor : anchors) {
            Objects.requireNonNull(anchor, "anchor");
            signalAnchors.put(anchor.signalId(), anchor);
        }
        topologyRevision++;
    }

    @Override
    public void removeSignalAnchors(Collection<Long> signalIds) {
        Objects.requireNonNull(signalIds, "signalIds");
        for (Long id : signalIds) {
            signalAnchors.remove(id);
        }
        topologyRevision++;
    }

    @Override
    public Collection<SignalAnchor> allSignalAnchors() {
        return Collections.unmodifiableCollection(signalAnchors.values());
    }

    @Override
    public void updateStations(Collection<StationAnchor> anchors) {
        Objects.requireNonNull(anchors, "anchors");
        boolean changed = false;
        for (StationAnchor anchor : anchors) {
            Objects.requireNonNull(anchor, "anchor");
            StationAnchor previous = stations.get(anchor.stationId());
            if (anchor.equals(previous)) continue;
            changed = true;
            stations.put(anchor.stationId(), anchor);
            if (previous != null && previous.edgeId() != anchor.edgeId()) {
                Set<String> oldBucket = stationIdsByEdge.get(previous.edgeId());
                if (oldBucket != null) {
                    oldBucket.remove(previous.stationId());
                    if (oldBucket.isEmpty()) {
                        stationIdsByEdge.remove(previous.edgeId());
                    }
                }
            }
            stationIdsByEdge.computeIfAbsent(anchor.edgeId(), ignored -> new LinkedHashSet<>())
                    .add(anchor.stationId());
        }
        if (changed) {
            if (l1Changes != null) l1Changes.stations = true;
            l1MapRevision = ++topologyRevision;
        }
    }

    @Override
    public void removeStations(Collection<String> stationIds) {
        Objects.requireNonNull(stationIds, "stationIds");
        boolean changed = false;
        for (String stationId : stationIds) {
            StationAnchor removed = stations.remove(stationId);
            if (removed != null) {
                changed = true;
                Set<String> bucket = stationIdsByEdge.get(removed.edgeId());
                if (bucket != null) {
                    bucket.remove(stationId);
                    if (bucket.isEmpty()) {
                        stationIdsByEdge.remove(removed.edgeId());
                    }
                }
            }
        }
        if (changed) {
            if (l1Changes != null) l1Changes.stations = true;
            l1MapRevision = ++topologyRevision;
        }
    }

    @Override
    public Collection<StationAnchor> allStations() {
        return Collections.unmodifiableCollection(stations.values());
    }

    @Override
    public List<StationAnchor> stationsOnEdge(long edgeId) {
        Set<String> ids = stationIdsByEdge.get(edgeId);
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        List<StationAnchor> result = new ArrayList<>(ids.size());
        for (String id : ids) {
            StationAnchor anchor = stations.get(id);
            if (anchor != null) {
                result.add(anchor);
            }
        }
        return List.copyOf(result);
    }

    @Override
    public void updateLines(Collection<LineMetadata> lineMetadatas) {
        Objects.requireNonNull(lineMetadatas, "lines");
        boolean changed = false;
        for (LineMetadata line : lineMetadatas) {
            Objects.requireNonNull(line, "line");
            changed |= !line.equals(lines.put(line.lineId(), line));
        }
        if (changed) linesChanged();
    }

    @Override
    public void removeLines(Collection<String> lineIds) {
        Objects.requireNonNull(lineIds, "lineIds");
        boolean changed = false;
        for (String lineId : lineIds) changed |= lines.remove(lineId) != null;
        if (changed) linesChanged();
    }

    private void linesChanged() {
        if (l1Changes != null) l1Changes.lines = true;
        l1MapRevision = ++topologyRevision;
    }

    @Override
    public Collection<LineMetadata> allLines() {
        return Collections.unmodifiableCollection(lines.values());
    }

    /** Registry keyed by owning level object, namespaced dimension ID, and network ID. */
    public static final class Manager {
        private record NetworkKey(Id dimension, long networkId) {}
        private final Map<Object, Map<NetworkKey, TrackNetwork>> levels = new IdentityHashMap<>();

        public synchronized TrackNetwork network(Object levelKey, String dimensionId, long networkId) {
            Objects.requireNonNull(levelKey, "levelKey");
            NetworkKey key = new NetworkKey(Id.parse(dimensionId), networkId);
            return levels.computeIfAbsent(levelKey, ignored -> new HashMap<>())
                    .computeIfAbsent(key, k -> new TrackNetwork(k.dimension(), k.networkId()));
        }

        public synchronized void releaseLevel(Object levelKey) {
            levels.remove(levelKey);
        }
    }
}
