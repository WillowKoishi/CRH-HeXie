package willow.train.hexie.compat.create.signal;

import java.util.ArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import willow.train.hexie.compat.create.track.CreateTrackGraphBridge;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.track.graph.TrackNetwork;

/** Track geometry beyond a manual train's bound route. Signal states and traffic are always read live. */
final class CreateLookahead {
    record Leg(DirectedEdge edge, double start, double length, boolean hasPoints) {}

    private record Version(String dimension, TrackNetwork network, long connections, int steer) {}
    private static final Map<UUID, CreateLookahead> CACHE = new ConcurrentHashMap<>();

    private final Version version;
    private final DirectedEdge tail;
    private final Long2ObjectLinkedOpenHashMap<Leg> path = new Long2ObjectLinkedOpenHashMap<>();
    private final List<Leg> points = new ArrayList<>();
    private double length;
    private boolean reachedEnd;

    static void invalidate(Set<String> dimensions) {
        CACHE.values().removeIf(preview -> dimensions.contains(preview.version.dimension()));
    }

    static void clear() { CACHE.clear(); }
    static void forget(UUID train) { CACHE.remove(train); }

    static CreateLookahead from(UUID train, String dimension, TrackNetwork network,
                                DirectedEdge tail, int steer, double range) {
        var version = new Version(dimension, network, network.connectionRevision(), steer);
        var old = CACHE.get(train);
        if (old != null && !old.version.equals(version)) old = null;
        if (old != null && old.tail.equals(tail) && (old.reachedEnd || old.length >= range)) return old;
        var next = new CreateLookahead(version, tail, range, old);
        CACHE.put(train, next);
        return next;
    }

    Leg leg(long edgeId) { return path.get(edgeId); }
    List<Leg> pointLegs() { return points; }

    private CreateLookahead(Version version, DirectedEdge tail, double range, CreateLookahead old) {
        this.version = version;
        this.tail = tail;
        DirectedEdge cursor = old == null ? tail : reuseSuffix(old);
        while (length < range) {
            DirectedEdge next = version.network().nextContinuation(cursor, version.steer()).orElse(null);
            if (next == null || !CreateTrackGraphBridge.isCreateEdge(next.edgeId())
                    || next.edgeId() == tail.edgeId() || path.containsKey(next.edgeId())) {
                reachedEnd = true;
                break;
            }
            double metres = version.network().arcLength(next.edgeId()).length();
            var ref = CreateTrackGraphBridge.lookupEdge(version.dimension(), next.edgeId()).orElse(null);
            var data = ref == null ? null : ref.edge().getEdgeData();
            add(next, metres, data != null && !data.getPoints().isEmpty());
            cursor = next;
        }
    }

    /** The route window advanced along the cached preview. Only walk beyond its old end. */
    private DirectedEdge reuseSuffix(CreateLookahead old) {
        var match = old.leg(tail.edgeId());
        if (!tail.equals(old.tail) && (match == null || !match.edge().equals(tail))) return tail;
        DirectedEdge cursor = tail;
        for (Leg leg : old.path.values()) {
            if (match != null && leg.start() <= match.start()) continue;
            add(leg.edge(), leg.length(), leg.hasPoints());
            cursor = leg.edge();
        }
        return cursor;
    }

    private void add(DirectedEdge edge, double metres, boolean hasPoints) {
        var leg = new Leg(edge, length, metres, hasPoints);
        path.put(edge.edgeId(), leg);
        if (hasPoints) points.add(leg);
        length += metres;
    }
}
