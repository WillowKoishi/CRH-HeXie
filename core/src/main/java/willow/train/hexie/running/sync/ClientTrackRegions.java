package willow.train.hexie.running.sync;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;
import willow.train.hexie.consist.sync.ConsistSyncProtocol.RegionMsg;
import willow.train.hexie.consist.sync.RegionSync;
import willow.train.hexie.running.sync.TrainMotionProtocol.RouteEdgeRef;
import willow.train.hexie.track.engine.ArcLengthTable;
import willow.train.hexie.track.engine.EdgeGeometry;
import willow.train.hexie.track.engine.RegionKey;
import willow.train.hexie.track.engine.RegionSnapshot;
import willow.train.hexie.track.graph.GraphTrackGeometry;
import willow.train.hexie.track.graph.TrackRoute;

/** Index only accepted region revisions. Each page that covers an edge owns one reference. */
final class ClientTrackRegions {
    private static final Comparator<EdgeGeometry> NEWEST = Comparator.comparingLong(EdgeGeometry::geometryRevision).reversed();
    private final RegionSync.Cache pages = new RegionSync.Cache();
    private final Map<String, Dimension> dimensions = new HashMap<>();
    private final int capacity;
    private final BiConsumer<String, Long> deleted;
    private long generation;

    ClientTrackRegions(int capacity, BiConsumer<String, Long> deleted) {
        if (capacity < 1) throw new IllegalArgumentException("Empty LRU");
        this.capacity = capacity;
        this.deleted = deleted;
    }

    Optional<RegionKey> receive(RegionMsg message) {
        var complete = pages.assemble(message);
        if (complete.isEmpty()) return Optional.empty();
        RegionKey key = complete.get().key();
        var msg = pages.resolveReferences(complete.get()).orElse(null);
        if (msg == null) return Optional.of(key);
        var before = pages.page(key).orElse(null);
        if (msg instanceof RegionMsg.Snapshot snapshot) {
            if (snapshot.subscribe()) pages.subscribe(key);
            pages.receive(snapshot.page());
        } else if (msg instanceof RegionMsg.Delta delta) {
            var missing = pages.receive(delta.patch());
            if (missing.isPresent()) return missing;
        } else if (msg instanceof RegionMsg.Leave) {
            pages.unsubscribe(key);
        }
        var after = pages.page(key).orElse(null);
        if (before != after) update(msg, before, after);
        return Optional.empty();
    }

    private void update(RegionMsg msg, RegionSnapshot before, RegionSnapshot after) {
        String dim = msg.key().dimensionId().toString();
        var index = dimensions.computeIfAbsent(dim, ignored -> new Dimension(capacity));
        Map<Long, EdgeGeometry> old = before == null ? Map.of() : before.edges();
        Map<Long, EdgeGeometry> current = after == null ? Map.of() : after.edges();
        var removed = msg instanceof RegionMsg.Delta delta ? delta.patch().removed() : old.keySet();
        for (Long id : removed) {
            if (current.containsKey(id) || !old.containsKey(id)) continue;
            if (index.replace(id, old.get(id), null)) generation++;
            // Leaving a subscription permits a short interpolation window. Deleting track does not.
            if (after != null && index.edge(id) == null) deleted.accept(dim, id);
        }
        for (var changed : msg.geometry().entrySet()) {
            if (index.replace(changed.getKey(), old.get(changed.getKey()), changed.getValue())) generation++;
        }
        if (index.edges.isEmpty()) dimensions.remove(dim);
    }

    private static final class Dimension {
        // The server sends one network per dimension. Network edge IDs and revision numbers are local.
        final Map<Long, List<EdgeGeometry>> edges = new HashMap<>();
        final ArcLengthTable.Cache lengths;

        Dimension(int capacity) { lengths = new ArcLengthTable.Cache(capacity); }

        EdgeGeometry edge(long id) {
            var versions = edges.get(id);
            return versions == null ? null : versions.get(0);
        }

        boolean replace(Long id, EdgeGeometry previous, EdgeGeometry next) {
            if (previous == next) return false;
            var owners = edges.computeIfAbsent(id, ignored -> new ArrayList<>(1));
            EdgeGeometry selected = owners.isEmpty() ? null : owners.get(0);
            if (previous != null) owners.remove(previous);
            if (next != null) owners.add(next);
            if (owners.isEmpty()) edges.remove(id);
            else if (owners.size() > 1) owners.sort(NEWEST);
            return selected != edge(id);
        }
    }

    Optional<EdgeGeometry> cachedEdge(long id) {
        for (var index : dimensions.values()) {
            var geometry = index.edge(id);
            if (geometry != null) return Optional.of(geometry);
        }
        return Optional.empty();
    }

    int count() {
        int count = 0;
        for (var index : dimensions.values()) count += index.edges.size();
        return count;
    }

    /** Valid while the route window, dimension and all of its selected geometries are unchanged. */
    static final class Route {
        final String dimension;
        final int revision;
        final TrackRoute track;
        private final EdgeGeometry[] geometries;
        private long generation;

        Route(String dimension, int revision, TrackRoute track, EdgeGeometry[] geometries, long generation) {
            this.dimension = dimension;
            this.revision = revision;
            this.track = track;
            this.geometries = geometries;
            this.generation = generation;
        }

        boolean matches(String dim, int revision) {
            return this.revision == revision && dimension.equals(dim);
        }

        private boolean unchanged(Dimension index, boolean allowMissing) {
            for (var geometry : geometries) {
                var current = index == null ? null : index.edge(geometry.edgeId());
                if (current != geometry && !(allowMissing && current == null)) return false;
            }
            return true;
        }
    }

    boolean current(Route route) {
        return route != null && route.generation == generation;
    }

    boolean safeWhileMissing(Route route) {
        return route.unchanged(dimensions.get(route.dimension), true);
    }

    Route resolve(String dim, int revision, List<RouteEdgeRef> edges, Route previous) {
        if (edges.isEmpty()) return null;
        Dimension index = dimensions.get(dim);
        if (index == null) return null;
        if (previous != null && previous.matches(dim, revision)
                && (current(previous) || previous.unchanged(index, false))) {
            previous.generation = generation;
            return previous;
        }
        EdgeGeometry[] geometries = new EdgeGeometry[edges.size()];
        for (int i = 0; i < edges.size(); i++) {
            var geometry = index.edge(edges.get(i).edgeId());
            if (geometry == null) return null;
            geometries[i] = geometry;
        }
        try {
            var segments = new ArrayList<TrackRoute.DirectedSegment>(edges.size());
            for (int i = 0; i < edges.size(); i++) {
                var track = new GraphTrackGeometry(index.lengths.get(geometries[i]));
                segments.add(new TrackRoute.DirectedSegment(track, !edges.get(i).forward()));
            }
            return new Route(dim, revision, TrackRoute.directed(segments), geometries, generation);
        } catch (IllegalArgumentException disconnected) {
            // Adjacent pages can arrive on different ticks while a junction changes.
            return null;
        }
    }
}
