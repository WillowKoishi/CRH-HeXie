package willow.train.hexie.track.engine;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import willow.train.hexie.base.math.Point3;

/** Index for one dimension/network. Owned by the railway tick thread. */
public final class RailwayGraph {
    /** chunks is the backend's full footprint, including intermediate chunks of long edges. */
    public record TrackEdge(EdgeGeometry geometry, Set<Long> chunks) {
        public TrackEdge {
            chunks = Set.copyOf(chunks);
            if (chunks.isEmpty()) throw new IllegalArgumentException("Missing track footprint");
        }
    }

    private static final class Page {
        long revision;
        Set<Long> edges = new LinkedHashSet<>();
        List<BoundaryPort> boundary = List.of();
        EndState availability = EndState.CONNECTED;
    }

    private final Id dimension;
    private final long network;
    private final Map<Long, TrackEdge> edges = new HashMap<>();
    // Stable slots let a directed ID fit in one long even when the backend uses all 64 edge-ID bits.
    private record EdgeVersion(long revision, int slot) {}
    private final Map<Long, EdgeVersion> history = new HashMap<>();
    private List<Long> backendIds;
    private final Map<Long, ChunkEdges> byChunk = new HashMap<>();

    /** Return stable snapshots to readers while reusing the same set between edits. */
    private static final class ChunkEdges {
        private Set<Long> ids = new LinkedHashSet<>();
        private Set<Long> snapshot;

        Set<Long> edit() {
            if (snapshot != null) {
                ids = new LinkedHashSet<>(ids);
                snapshot = null;
            }
            return ids;
        }

        Set<Long> snapshot() {
            if (snapshot == null) snapshot = Collections.unmodifiableSet(ids);
            return snapshot;
        }
    }

    private final Map<RegionKey, Page> pages = new HashMap<>();
    private final Map<Long, Set<DirectedEdge>> exits = new HashMap<>();
    private final Map<Long, Map<RegionKey, List<RegionKey>>> portsByNode = new HashMap<>();
    private final Map<Long, RegionKey> switchRegions = new HashMap<>();
    private long loadGeneration;

    public RailwayGraph(Id dimension, long network) {
        this.dimension = dimension;
        this.network = network;
    }

    public RegionKey region(long chunkKey) {
        return RegionKey.fromChunk(dimension, network, (int) chunkKey, (int) (chunkKey >> 32));
    }

    Set<RegionKey> regions(long edgeId) {
        var track = edges.get(edgeId);
        if (track == null) throw new IllegalArgumentException("Route cursor needs a current edge: " + edgeId);
        return regions(track);
    }

    private Set<RegionKey> regions(TrackEdge edge) {
        var keys = new LinkedHashSet<RegionKey>();
        for (long chunk : edge.chunks()) keys.add(region(chunk));
        return keys;
    }

    /** Initial import. Runtime track edits go through replaceChunk. */
    public void addEdge(TrackEdge track) {
        long id = track.geometry().edgeId();
        if (edges.containsKey(id)) throw new IllegalArgumentException("Duplicate edge " + id);
        index(revised(track));
        loadGeneration++;
    }

    private TrackEdge revised(TrackEdge track) {
        var g = track.geometry();
        var previous = history.get(g.edgeId());
        if (previous == null) return track;
        var geometry = new EdgeGeometry(
                g.edgeId(), g.fromNode(), g.toNode(), previous.revision() + 1, g.samples(), g.rollRad());
        return new TrackEdge(geometry, track.chunks());
    }

    private void index(TrackEdge track) {
        var geometry = track.geometry();
        long id = geometry.edgeId();
        edges.put(id, track);
        var previous = history.get(id);
        int slot = previous == null ? history.size() : previous.slot();
        if (previous == null && backendIds != null) backendIds.add(id);
        history.put(id, new EdgeVersion(geometry.geometryRevision(), slot));
        for (long chunk : track.chunks()) byChunk.computeIfAbsent(chunk, k -> new ChunkEdges()).edit().add(id);
        for (var key : regions(track)) page(key).edges.add(id);
        exits.computeIfAbsent(geometry.fromNode(), k -> new LinkedHashSet<>()).add(new DirectedEdge(id, Direction.FORWARD));
        exits.computeIfAbsent(geometry.toNode(), k -> new LinkedHashSet<>()).add(new DirectedEdge(id, Direction.BACKWARD));
    }

    private void unindex(TrackEdge track) {
        var geometry = track.geometry();
        long id = geometry.edgeId();
        edges.remove(id);
        for (long chunk : track.chunks()) {
            var bucket = byChunk.get(chunk);
            bucket.edit().remove(id);
            if (bucket.ids.isEmpty()) byChunk.remove(chunk);
        }
        for (var key : regions(track)) page(key).edges.remove(id);
        removeFrom(exits, geometry.fromNode(), new DirectedEdge(id, Direction.FORWARD));
        removeFrom(exits, geometry.toNode(), new DirectedEdge(id, Direction.BACKWARD));
    }

    private static <T> void removeFrom(Map<Long, Set<T>> index, long key, T value) {
        var bucket = index.get(key);
        bucket.remove(value);
        if (bucket.isEmpty()) index.remove(key);
    }

    private Page page(RegionKey key) {
        if (!dimension.equals(key.dimensionId()) || network != key.networkId()) {
            throw new IllegalArgumentException("Foreign region " + key);
        }
        return pages.computeIfAbsent(key, k -> new Page());
    }

    public void loadPage(RegionKey key, long revision, List<BoundaryPort> ports) {
        var page = page(key);
        page.revision = revision;
        page.availability = EndState.CONNECTED;
        setBoundary(key, ports);
        loadGeneration++;
    }

    private void setBoundary(RegionKey key, List<BoundaryPort> ports) {
        var page = page(key);
        for (var old : page.boundary) {
            var owners = portsByNode.get(old.nodeId());
            if (owners != null) {
                owners.remove(key);
                if (owners.isEmpty()) portsByNode.remove(old.nodeId());
            }
        }
        page.boundary = List.copyOf(ports);
        for (var port : ports) {
            portsByNode.computeIfAbsent(port.nodeId(), n -> new HashMap<>())
                       .computeIfAbsent(key, k -> new ArrayList<>()).add(port.neighbor());
        }
    }

    public void setAvailability(RegionKey region, EndState state) {
        if (state == EndState.TRUE_END) throw new IllegalArgumentException("TRUE_END describes a node");
        page(region).availability = state;
        loadGeneration++;
    }

    EndState availability(RegionKey key) {
        Page page = pages.get(key);
        return page == null ? EndState.NOT_FETCHED : page.availability;
    }

    /** Changes when a page or its edge membership changes, including edits that preserve edge IDs. */
    public long loadGeneration() { return loadGeneration; }

    Set<RegionKey> neighbors(long node) {
        var result = new LinkedHashSet<RegionKey>();
        var at = portsByNode.get(node);
        if (at != null) at.values().forEach(result::addAll);
        return result;
    }

    Set<DirectedEdge> exits(long node) { return exits.getOrDefault(node, Set.of()); }

    public int exitCount(long node) { return exits(node).size(); }

    /** Public read-only view of all directed edges exiting {@code node}. */
    public Set<DirectedEdge> exitsFrom(long node) {
        Set<DirectedEdge> set = exits.get(node);
        return set == null ? Set.of() : Set.copyOf(set);
    }

    /** Public read-only snapshot of every edge ID currently indexed in this graph. */
    public Set<Long> allEdgeIds() {
        return Set.copyOf(edges.keySet());
    }

    /** Number of edges currently indexed in this graph. */
    public int edgeCount() {
        return edges.size();
    }

    /** O(1) lookup of a node's world position from an incident edge, or {@code null} if unknown. */
    public Point3 nodePosition(long nodeId) {
        Set<DirectedEdge> incident = exits.get(nodeId);
        if (incident == null || incident.isEmpty()) return null;
        DirectedEdge first = incident.iterator().next();
        TrackEdge track = edges.get(first.edgeId());
        if (track == null) return null;
        List<Point3> samples = track.geometry().samples();
        return first.direction() == Direction.FORWARD ? samples.get(0) : samples.get(samples.size() - 1);
    }

    /** Non-throwing edge geometry lookup. */
    public Optional<EdgeGeometry> findGeometry(long id) {
        TrackEdge edge = edges.get(id);
        return edge == null ? Optional.empty() : Optional.of(edge.geometry());
    }

    long directedId(DirectedEdge edge) {
        return 2L * history.get(edge.edgeId()).slot() + (edge.direction() == Direction.FORWARD ? 0 : 1);
    }

    /** Resolves an entry of SearchStep.Cycle in the network that produced it. */
    public DirectedEdge directedEdge(long directedId) {
        // Most graphs never produce a cycle result. Reconstruct the reverse lookup only on
        // demand, including deleted edges whose slots must survive removal and reinsertion.
        if (backendIds == null) {
            backendIds = new ArrayList<>(Collections.nCopies(history.size(), 0L));
            history.forEach((id, version) -> backendIds.set(version.slot(), id));
        }
        return new DirectedEdge(backendIds.get(Math.toIntExact(directedId >>> 1)),
                (directedId & 1) == 0 ? Direction.FORWARD : Direction.BACKWARD);
    }

    RegionKey switchRegion(long node) { return switchRegions.get(node); }

    public EndState endState(DirectedEdge incoming) {
        var geometry = geometry(incoming.edgeId());
        long node = incoming.direction() == Direction.FORWARD ? geometry.toNode() : geometry.fromNode();
        for (var region : neighbors(node)) {
            var state = availability(region);
            if (state != EndState.CONNECTED) return state;
        }
        var incident = exits(node);
        return incident.size() == 1 && incident.contains(incoming.reverse()) ? EndState.TRUE_END : EndState.CONNECTED;
    }

    public void locateSwitch(long nodeId, RegionKey key) {
        page(key);
        switchRegions.put(nodeId, key);
    }

    public Set<Long> edgesInChunk(long chunk) {
        var bucket = byChunk.get(chunk);
        return bucket == null ? Set.of() : bucket.snapshot();
    }

    private Set<Long> indexedEdges(long chunk) {
        var bucket = byChunk.get(chunk);
        return bucket == null ? Set.of() : bucket.ids;
    }

    public boolean hasEdge(long id) { return edges.containsKey(id); }

    /** The indexed revision and the backend's actual chunk footprint, both immutable. */
    public TrackEdge trackEdge(long id) {
        TrackEdge edge = edges.get(id);
        if (edge == null) throw new IllegalArgumentException("Unknown edge " + id);
        return edge;
    }

    public EdgeGeometry geometry(long id) {
        return trackEdge(id).geometry();
    }

    public RegionSnapshot snapshot(RegionKey key) {
        Page page = pages.get(key);
        if (page == null || page.availability != EndState.CONNECTED) throw new IllegalStateException("Missing page " + key);
        var geometry = new LinkedHashMap<Long, EdgeGeometry>();
        for (long id : page.edges) geometry.put(id, geometry(id));
        return new RegionSnapshot(new RegionPage(key, page.revision, page.edges.stream().sorted().toList(), page.boundary), geometry);
    }

    /** The backend supplies the new contents of just this chunk (including moved tracks' full footprints).
     * An edge leaving the chunk can be retained by including its replacement at the new location. */
    public List<RegionPatch> replaceChunk(long chunk, Collection<TrackEdge> replacements,
                                          Map<RegionKey, List<BoundaryPort>> changedBoundaries) {
        var removed = new LinkedHashSet<>(indexedEdges(chunk));
        for (var next : replacements) removed.remove(next.geometry().edgeId());
        return editChunk(chunk, replacements, removed, changedBoundaries);
    }

    /** A block or backend event with exact hits can leave other tracks in the same chunk alone. */
    public List<RegionPatch> editChunk(long chunk, Collection<TrackEdge> replacements,
                                       Set<Long> removedIds, Map<RegionKey, List<BoundaryPort>> changedBoundaries) {
        var bucket = indexedEdges(chunk);
        if (!bucket.containsAll(removedIds)) throw new IllegalArgumentException("Removal outside edited chunk");
        var affected = new LinkedHashSet<>(removedIds);
        var incoming = new LinkedHashMap<Long, TrackEdge>();
        for (TrackEdge track : replacements) {
            long id = track.geometry().edgeId();
            if (!bucket.contains(id) && !track.chunks().contains(chunk)) throw new IllegalArgumentException("Unrelated edge " + id);
            if (incoming.put(id, track) != null) throw new IllegalArgumentException("Duplicate replacement " + id);
        }
        affected.addAll(incoming.keySet());
        var changed = new LinkedHashMap<RegionKey, Map<Long, EdgeGeometry>>();
        var removed = new HashMap<RegionKey, Set<Long>>();
        var dirty = new LinkedHashSet<RegionKey>();
        var boundaries = new LinkedHashMap<RegionKey, List<BoundaryPort>>();
        changedBoundaries.forEach((key, ports) -> {
            var immutable = List.copyOf(ports);
            if (!page(key).boundary.equals(immutable)) {
                boundaries.put(key, immutable);
                dirty.add(key);
            }
        });
        for (long id : affected) {
            TrackEdge old = edges.get(id);
            TrackEdge next = incoming.get(id);
            Set<RegionKey> nextKeys = next == null ? Set.of() : regions(next);
            if (old != null) {
                touchSwitches(old, dirty);
                for (var key : regions(old)) {
                    dirty.add(key);
                    if (!nextKeys.contains(key)) removed.computeIfAbsent(key, k -> new LinkedHashSet<>()).add(id);
                }
                unindex(old);
            }
            if (next != null) {
                next = revised(next);
                index(next);
                touchSwitches(next, dirty);
                for (var key : nextKeys) {
                    dirty.add(key);
                    changed.computeIfAbsent(key, k -> new LinkedHashMap<>()).put(id, next.geometry());
                }
            }
        }
        var patches = new ArrayList<RegionPatch>();
        for (var key : dirty) {
            var page = page(key);
            var boundary = Optional.ofNullable(boundaries.get(key));
            boundary.ifPresent(ports -> setBoundary(key, ports));
            long base = page.revision++;
            patches.add(new RegionPatch(key, base, page.revision, changed.getOrDefault(key, Map.of()),
                                        removed.getOrDefault(key, Set.of()), boundary));
        }
        if (!dirty.isEmpty()) loadGeneration++;
        return List.copyOf(patches);
    }

    private void touchSwitches(TrackEdge edge, Set<RegionKey> dirty) {
        var g = edge.geometry();
        for (long node : new long[]{g.fromNode(), g.toNode()}) {
            var region = switchRegions.get(node);
            if (region != null) dirty.add(region);
        }
    }
}
