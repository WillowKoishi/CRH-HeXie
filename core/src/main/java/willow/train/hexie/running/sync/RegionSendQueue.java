package willow.train.hexie.running.sync;

import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import willow.train.hexie.consist.sync.ConsistSyncProtocol;
import willow.train.hexie.consist.sync.ConsistSyncProtocol.RegionMsg;
import willow.train.hexie.consist.sync.RegionSync;
import willow.train.hexie.running.runtime.TrainSimulationWorld.RoutePages;
import willow.train.hexie.track.engine.RegionKey;
import willow.train.hexie.track.engine.RegionPatch;
import willow.train.hexie.track.engine.RegionSnapshot;

/** Per connection. Only the last fragment commits a page to the ordered client's known set. */
final class RegionSendQueue {
    private final RegionSync.Cache sent = new RegionSync.Cache();
    private final Map<RegionKey, RegionMsg> pending = new LinkedHashMap<>();
    private final Map<RegionKey, Transfer> partial = new LinkedHashMap<>();
    private final Set<RegionKey> recovery = new LinkedHashSet<>();
    private long budgetTick = Long.MIN_VALUE;
    private int remaining;

    private record Transfer(RegionMsg original, byte[] bytes, int offset) {}

    void beginTick(long tick) {
        if (budgetTick != tick) {
            budgetTick = tick;
            remaining = ServerTrainSyncScheduler.REGION_BYTES_PER_TICK;
        }
    }

    void snapshot(RegionSnapshot page, boolean repair) {
        RegionKey key = page.page().key();
        if (repair && recovery.contains(key)) {
            RegionMsg current = pending.get(key);
            if (current == null && partial.containsKey(key)) current = partial.get(key).original();
            if (current instanceof RegionMsg.Snapshot queued
                    && queued.page().page().regionRevision() >= page.page().regionRevision()) return;
        }
        partial.remove(key);
        pending.put(key, new RegionMsg.Snapshot(page, true));
        if (repair) recovery.add(key);
    }

    void leave(RegionKey key) {
        recovery.remove(key);
        pending.remove(key);
        if (partial.remove(key) != null || sent.page(key).isPresent()) {
            pending.put(key, new RegionMsg.Leave(key));
        }
    }

    void patch(RegionPatch next, RegionSync.Subscription subscription) {
        RegionKey key = next.key();
        RegionMsg queued = pending.get(key);
        RegionMsg previous = queued;
        if (previous == null && partial.containsKey(key)) previous = partial.get(key).original();
        long revision;
        if (previous instanceof RegionMsg.Snapshot s) revision = s.page().page().regionRevision();
        else if (previous instanceof RegionMsg.Delta d) revision = d.patch().newRevision();
        else revision = sent.page(key).orElseThrow().page().regionRevision();
        if (next.newRevision() <= revision) return;
        if (next.baseRevision() != revision) {
            // Coalescing across a missing edit would incorrectly acknowledge a stale page.
            snapshot(subscription.subscribe(key), true);
            return;
        }
        if (queued instanceof RegionMsg.Snapshot snapshot) {
            pending.put(key, new RegionMsg.Snapshot(snapshot.page().apply(next), true));
        } else if (queued instanceof RegionMsg.Delta delta) {
            // Retain only the final edit of each edge while preserving the client's base revision.
            RegionPatch first = delta.patch();
            var changed = new HashMap<>(first.changed());
            var removed = new HashSet<>(first.removed());
            next.removed().forEach(changed::remove);
            changed.putAll(next.changed());
            removed.addAll(next.removed());
            removed.removeAll(next.changed().keySet());
            pending.put(key, new RegionMsg.Delta(new RegionPatch(key, first.baseRevision(),
                    next.newRevision(), changed, removed, next.boundary().or(first::boundary))));
        } else {
            pending.put(key, new RegionMsg.Delta(next));
        }
    }

    boolean ready(Set<RegionKey> keys) {
        for (var key : keys) {
            if (partial.containsKey(key) || pending.containsKey(key) || sent.page(key).isEmpty()) return false;
        }
        return true;
    }

    boolean hasGeometry(RoutePages route) {
        RegionKey network = route.regions().iterator().next();
        for (var edge : route.edges()) if (!sent.hasGeometry(network, edge)) return false;
        return true;
    }

    void drainBackground(List<byte[]> out) {
        if (remaining == 0 || (pending.isEmpty() && partial.isEmpty())) return;
        var order = new LinkedHashSet<RegionKey>();
        pending.forEach((key, msg) -> {
            if (msg instanceof RegionMsg.Leave) order.add(key);
        });
        order.addAll(recovery);
        order.addAll(partial.keySet());
        order.addAll(pending.keySet());
        drain(order, out);
    }

    void drain(Collection<RegionKey> keys, List<byte[]> out) {
        if (remaining == 0) return;
        for (var key : keys) {
            while (remaining > 0 && (partial.containsKey(key) || pending.containsKey(key))) {
                Transfer transfer = partial.get(key);
                if (transfer == null) {
                    RegionMsg msg = pending.get(key);
                    RegionMsg wire = recovery.contains(key) ? msg : sent.referenceSharedEdges(msg);
                    byte[] encoded = ConsistSyncProtocol.REGION_CODEC.encode(wire);
                    // A leave or revision change can overtake a partially sent page. References
                    // are safe only when the complete message goes out in this ordered drain.
                    if (encoded.length > remaining && !wire.references().isEmpty()) {
                        encoded = ConsistSyncProtocol.REGION_CODEC.encode(msg);
                    }
                    transfer = new Transfer(msg, encoded, 0);
                }
                byte[] bytes = transfer.bytes();
                int offset = transfer.offset();
                byte[] frame;
                if (offset == 0 && bytes.length <= remaining) {
                    frame = bytes;
                } else {
                    // Charge the exact encoded header, including the variable-length dimension ID.
                    int header = ConsistSyncProtocol.REGION_CODEC.encode(
                            new RegionMsg.Fragment(key, offset, false, new byte[0])).length;
                    if (remaining <= header || transfer.original() instanceof RegionMsg.Leave) return;
                    int end = Math.min(bytes.length, offset + remaining - header);
                    frame = ConsistSyncProtocol.REGION_CODEC.encode(new RegionMsg.Fragment(
                            key, offset, end == bytes.length, Arrays.copyOfRange(bytes, offset, end)));
                    if (end < bytes.length) {
                        if (offset == 0) pending.remove(key);
                        partial.put(key, new Transfer(transfer.original(), bytes, end));
                        out.add(frame);
                        remaining -= frame.length;
                        return;
                    }
                }
                out.add(frame);
                remaining -= frame.length;
                if (offset == 0) pending.remove(key);
                else partial.remove(key);
                recovery.remove(key);
                if (transfer.original() instanceof RegionMsg.Snapshot snapshot) {
                    sent.subscribe(key);
                    sent.receive(snapshot.page());
                } else if (transfer.original() instanceof RegionMsg.Delta delta) {
                    sent.receive(delta.patch());
                } else {
                    sent.unsubscribe(key);
                }
            }
            if (remaining == 0) return;
        }
    }
}
