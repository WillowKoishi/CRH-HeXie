package willow.train.hexie.custom.asset;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Game-thread state for one connection. Queued downloads retain hashes, never image bodies. */
public final class ImageDeliveryQueue {
    private static final int CAPACITY = 4096;
    private final Set<String> waiting = new LinkedHashSet<>();
    private final Set<String> active = new HashSet<>();
    private final Set<String> publishedDuringRead = new HashSet<>();
    private final LinkedHashMap<String, Long> dispatched = new LinkedHashMap<>();

    public boolean offer(String hash, long now) {
        if (waiting.contains(hash) || active.contains(hash)) return true;
        // A pull can already be in transit when its push leaves this connection.
        Long last = dispatched.get(hash);
        if (last != null && now - last < 1000) return true;
        if (waiting.size() + active.size() >= CAPACITY) return false;
        waiting.add(hash);
        return true;
    }

    public void published(String hash) {
        if (active.contains(hash)) publishedDuringRead.add(hash);
    }

    public boolean canBegin() { return active.isEmpty() && !waiting.isEmpty(); }

    /** Only one read per lane can be outstanding. The next batch starts after dispatch. */
    public List<String> begin(int limit) {
        return begin(limit, null);
    }

    /** Generic and sticker downloads share a single client assembler keyed by hash. */
    public List<String> begin(int limit, ImageDeliveryQueue other) {
        if (!canBegin()) return List.of();
        List<String> batch = new ArrayList<>(Math.min(limit, waiting.size()));
        var iterator = waiting.iterator();
        while (iterator.hasNext() && batch.size() < limit) {
            String hash = iterator.next();
            if (other != null && other.active.contains(hash)) continue;
            iterator.remove();
            active.add(hash);
            batch.add(hash);
        }
        return batch;
    }

    public void retry() {
        waiting.addAll(active);
        active.clear();
        publishedDuringRead.clear();
    }

    /** False means a previously missing image became available after this read started. */
    public boolean finish(String hash, boolean sent, long now) {
        active.remove(hash);
        boolean updated = publishedDuringRead.remove(hash);
        if (!sent && updated) {
            waiting.add(hash);
            return false;
        }
        if (sent) delivered(hash, now);
        return true;
    }

    /** Only successful dispatch satisfies a matching request from the other lane. */
    public void delivered(String hash, long now) {
        waiting.remove(hash);
        dispatched.remove(hash);
        dispatched.put(hash, now);
        if (dispatched.size() > CAPACITY) dispatched.remove(dispatched.keySet().iterator().next());
    }
}
