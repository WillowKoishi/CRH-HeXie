package willow.train.hexie.consist.sync;

import java.io.ByteArrayOutputStream;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import willow.train.hexie.consist.sync.ConsistSyncProtocol.RegionMsg;
import willow.train.hexie.track.engine.EdgeGeometry;
import willow.train.hexie.track.engine.Id;
import willow.train.hexie.track.engine.RegionKey;
import willow.train.hexie.track.engine.RegionPage;
import willow.train.hexie.track.engine.RegionPatch;
import willow.train.hexie.track.engine.RegionSnapshot;

/** One client cache and one server subscription per connection. Recovery always names a single page. */
public final class RegionSync {
    private RegionSync() {}

    public static final class Subscription {
        private final Function<RegionKey, RegionSnapshot> snapshotFor;
        private final Set<RegionKey> wanted = new HashSet<>();

        public Subscription(Function<RegionKey, RegionSnapshot> snapshotFor) {
            this.snapshotFor = Objects.requireNonNull(snapshotFor);
        }

        public RegionSnapshot subscribe(RegionKey key) {
            var snapshot = snapshotFor.apply(key);
            if (!key.equals(snapshot.page().key())) throw new IllegalArgumentException("Wrong subscription region");
            subscribe(snapshot);
            return snapshot;
        }

        public void subscribe(RegionSnapshot snapshot) { wanted.add(snapshot.page().key()); }

        public void unsubscribe(RegionKey key) { wanted.remove(key); }

        public List<RegionPatch> publish(Collection<RegionPatch> patches) {
            return patches.stream().filter(patch -> wanted.contains(patch.key())).toList();
        }

        public Optional<RegionSnapshot> recover(RegionKey key) {
            return wanted.contains(key) ? Optional.of(snapshotFor.apply(key)) : Optional.empty();
        }
    }

    public static final class Cache {
        private final Set<RegionKey> wanted = new HashSet<>();
        private final Map<RegionKey, RegionSnapshot> pages = new HashMap<>();
        private final Map<RegionKey, ByteArrayOutputStream> fragments = new HashMap<>();

        private record EdgeKey(Id dimension, long network, long edge, long revision) {}
        private static final class Owners {
            final EdgeGeometry geometry;
            int count;
            Owners(EdgeGeometry geometry) { this.geometry = geometry; }
        }
        private final Map<EdgeKey, Owners> shared = new HashMap<>();

        private void index(RegionKey key, EdgeGeometry edge, int delta) {
            var id = new EdgeKey(key.dimensionId(), key.networkId(), edge.edgeId(), edge.geometryRevision());
            Owners owners = shared.computeIfAbsent(id, ignored -> new Owners(edge));
            owners.count += delta;
            if (owners.count == 0) shared.remove(id);
        }

        /** Only complete pages on this connection may supply an edge. Never reference the target itself. */
        private EdgeGeometry sharedEdge(RegionKey key, long id, long revision) {
            Owners owners = shared.get(new EdgeKey(key.dimensionId(), key.networkId(), id, revision));
            if (owners == null) return null;
            if (owners.count == 1) {
                var current = pages.get(key);
                var own = current == null ? null : current.edges().get(id);
                if (own != null && own.geometryRevision() == revision) return null;
            }
            return owners.geometry;
        }

        public RegionMsg referenceSharedEdges(RegionMsg msg) {
            Map<Long, Long> refs = new HashMap<>();
            for (var edge : msg.geometry().values()) {
                if (sharedEdge(msg.key(), edge.edgeId(), edge.geometryRevision()) != null) {
                    refs.put(edge.edgeId(), edge.geometryRevision());
                }
            }
            if (refs.isEmpty()) return msg;
            var inline = new HashMap<>(msg.geometry());
            refs.keySet().forEach(inline::remove);
            return withGeometry(msg, inline, refs);
        }

        /** Missing or changed owners require a self-contained GET_REGION response. */
        public Optional<RegionMsg> resolveReferences(RegionMsg msg) {
            if (msg.references().isEmpty()) return Optional.of(msg);
            var edges = new HashMap<>(msg.geometry());
            for (var ref : msg.references().entrySet()) {
                EdgeGeometry edge = sharedEdge(msg.key(), ref.getKey(), ref.getValue());
                if (edge == null) return Optional.empty();
                edges.put(ref.getKey(), edge);
            }
            return Optional.of(withGeometry(msg, edges, Map.of()));
        }

        private static RegionMsg withGeometry(RegionMsg msg, Map<Long, EdgeGeometry> edges, Map<Long, Long> refs) {
            if (msg instanceof RegionMsg.Snapshot s) {
                var page = s.page().page();
                var updated = new RegionPage(page.key(), page.regionRevision(),
                        edges.keySet().stream().sorted().toList(), page.boundary());
                return new RegionMsg.Snapshot(new RegionSnapshot(updated, edges), s.subscribe(), refs);
            }
            var patch = ((RegionMsg.Delta) msg).patch();
            return new RegionMsg.Delta(new RegionPatch(patch.key(), patch.baseRevision(), patch.newRevision(),
                    edges, patch.removed(), patch.boundary()), refs);
        }

        /** A higher priority page may be sent between fragments of a background page. */
        public Optional<RegionMsg> assemble(RegionMsg msg) {
            if (!(msg instanceof RegionMsg.Fragment f)) {
                fragments.remove(msg.key());
                return Optional.of(msg);
            }
            if (f.offset() == 0) fragments.put(f.key(), new ByteArrayOutputStream());
            var buffer = fragments.get(f.key());
            if (buffer == null || buffer.size() != f.offset() || f.data().length == 0) {
                fragments.remove(f.key());
                throw new IllegalArgumentException("Out-of-order track region fragment");
            }
            buffer.writeBytes(f.data());
            if (!f.last()) return Optional.empty();
            fragments.remove(f.key());
            RegionMsg complete = ConsistSyncProtocol.REGION_CODEC.decode(buffer.toByteArray());
            if (complete instanceof RegionMsg.Fragment || !complete.key().equals(f.key())) {
                throw new IllegalArgumentException("Invalid fragmented region message");
            }
            return Optional.of(complete);
        }

        public void subscribe(RegionKey key) { wanted.add(key); }

        public void unsubscribe(RegionKey key) {
            wanted.remove(key);
            var old = pages.remove(key);
            if (old != null) old.edges().values().forEach(edge -> index(key, edge, -1));
            fragments.remove(key);
        }

        public Optional<RegionSnapshot> page(RegionKey key) { return Optional.ofNullable(pages.get(key)); }

        /** A delivered page can be empty or stale while its geometry is being repaired. */
        public boolean hasGeometry(RegionKey network, EdgeGeometry edge) {
            return shared.containsKey(new EdgeKey(network.dimensionId(), network.networkId(),
                    edge.edgeId(), edge.geometryRevision()));
        }

        public void receive(RegionSnapshot snapshot) {
            var page = snapshot.page();
            if (!wanted.contains(page.key())) return;
            var previous = pages.get(page.key());
            // A missing page is initially represented by an empty revision-zero snapshot.
            // Accept its first real contents even when the graph's initial revision is also zero.
            boolean fillsMissingPage = previous != null && previous.page().regionRevision() == 0
                    && previous.edges().isEmpty() && previous.page().boundary().isEmpty()
                    && page.regionRevision() == 0 && (!snapshot.edges().isEmpty() || !page.boundary().isEmpty());
            if (previous == null || fillsMissingPage || page.regionRevision() > previous.page().regionRevision()) {
                if (previous != null) previous.edges().values().forEach(edge -> index(page.key(), edge, -1));
                snapshot.edges().values().forEach(edge -> index(page.key(), edge, 1));
                pages.put(page.key(), snapshot);
            }
        }

        public Optional<RegionKey> receive(RegionPatch patch) {
            if (!wanted.contains(patch.key())) return Optional.empty();
            var previous = pages.get(patch.key());
            if (previous == null) return Optional.of(patch.key());
            long revision = previous.page().regionRevision();
            if (patch.newRevision() <= revision) return Optional.empty();
            if (patch.baseRevision() != revision) return Optional.of(patch.key());
            RegionSnapshot updated = previous.apply(patch);
            for (long id : patch.removed()) {
                if (patch.changed().containsKey(id)) continue;
                EdgeGeometry old = previous.edges().get(id);
                if (old != null) index(patch.key(), old, -1);
            }
            patch.changed().forEach((id, edge) -> {
                EdgeGeometry old = previous.edges().get(id);
                if (old != null) index(patch.key(), old, -1);
                index(patch.key(), edge, 1);
            });
            pages.put(patch.key(), updated);
            return Optional.empty();
        }
    }
}
