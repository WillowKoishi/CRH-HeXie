package willow.train.hexie.custom.asset;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;

/** Server-thread routing of missing image requests. A null dimension denotes world-wide paint. */
public final class ImageRecoveryQueue {
    public record Image(String hash, String dimension) {}
    public record Query(UUID player, Image image) {}

    private static final int MAX_PENDING = 4096;
    private static final long PROBE_WINDOW_MS = 300_000;
    private static final long RESPONSE_MS = 3_000;

    private static final class Pending {
        final Set<UUID> waiting = new HashSet<>();
        final Set<UUID> queried = new HashSet<>();
        final long expires;
        boolean serverRequested;
        UUID donor;
        int lastChunk = -1;
        boolean available;
        long next;
        Pending(long now) { expires = now + PROBE_WINDOW_MS; }
    }

    private final Map<Image, Pending> pending = new LinkedHashMap<>();
    private long nextPoll;
    private boolean pendingDeliveries;

    public void request(Image image, UUID requester, long now) {
        Pending p = pending.get(image);
        if (p == null || (!p.available && now >= p.expires)) {
            if (p == null && pending.size() >= MAX_PENDING) {
                var oldest = pending.values().iterator();
                Pending first = oldest.next();
                if (first.available || now < first.expires) return;
                oldest.remove();
            }
            Pending previous = pending.remove(image);
            p = new Pending(now);
            if (previous != null) p.waiting.addAll(previous.waiting);
            pending.put(image, p);
            nextPoll = 0;
        }
        if (requester == null) p.serverRequested = true;
        else p.waiting.add(requester);
    }

    public boolean isEmpty() { return pending.isEmpty(); }

    public boolean shouldPoll(long now) {
        return !pending.isEmpty() && now >= nextPoll;
    }

    /** Merge a login cache check with an outstanding repair for the same hash. */
    public boolean queryPaintDirectly(UUID player, String hash, long now) {
        Image image = new Image(hash, null);
        Pending p = pending.get(image);
        if (p == null || now >= p.expires) {
            request(image, null, now);
            p = pending.get(image);
        }
        if (p == null || p.available || now < p.next || p.waiting.contains(player)
                || !p.queried.add(player)) return false;
        p.donor = player;
        p.next = now + RESPONSE_MS;
        return true;
    }

    /** Try one known holder first. A player may also have a local copy from a previous visit. */
    public List<Query> poll(long now, Map<UUID, String> online, BiPredicate<UUID, String> known) {
        if (!shouldPoll(now)) return List.of();
        nextPoll = Long.MAX_VALUE;
        List<Query> result = new ArrayList<>();
        int paintBudget = 16;
        int stickerBudget = 1;
        var it = pending.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            Pending p = entry.getValue();
            if (p.available) continue;
            if (now >= p.expires) {
                // Stop probing. A later login can still repair the image for connected waiters.
                if (p.waiting.isEmpty()) {
                    it.remove();
                } else {
                    p.serverRequested = false;
                    p.queried.clear();
                }
                continue;
            }
            Image image = entry.getKey();
            boolean sticker = image.dimension() != null;
            if (now < p.next || (sticker ? stickerBudget : paintBudget) == 0) {
                nextPoll = Math.min(nextPoll, Math.min(p.next, p.expires));
                continue;
            }
            UUID candidate = null;
            for (var peer : online.entrySet()) {
                UUID id = peer.getKey();
                if (sticker && !image.dimension().equals(peer.getValue())) continue;
                if (p.waiting.contains(id) || p.queried.contains(id)) continue;
                if (known.test(id, image.hash())) {
                    candidate = id;
                    break;
                }
                if (candidate == null) candidate = id;
            }
            p.next = now + RESPONSE_MS;
            nextPoll = Math.min(nextPoll, Math.min(p.next, p.expires));
            if (candidate == null) continue;
            p.donor = candidate;
            p.lastChunk = -1;
            p.queried.add(candidate);
            result.add(new Query(candidate, image));
            if (sticker) stickerBudget--;
            else paintBudget--;
        }
        return result;
    }

    public void progress(Image image, UUID player, int index, long now) {
        Pending p = pending.get(image);
        if (p == null || !player.equals(p.donor) || index <= p.lastChunk) return;
        p.lastChunk = index;
        p.next = now + RESPONSE_MS;
    }

    public void forget(Image image) { pending.remove(image); }

    public void restored(String hash, boolean sticker, UUID source) {
        if (sticker) {
            pending.forEach((image, p) -> {
                if (image.dimension() != null && image.hash().equals(hash)) ready(p, source);
            });
        } else {
            Pending p = pending.get(new Image(hash, null));
            if (p != null) ready(p, source);
        }
    }

    private void ready(Pending p, UUID source) {
        p.waiting.remove(source);
        p.available = true;
        pendingDeliveries = true;
    }

    /** A saturated connection keeps its waiting entry until its download queue accepts it. */
    public void deliver(BiPredicate<UUID, Image> offer) {
        if (!pendingDeliveries) return;
        pendingDeliveries = false;
        var it = pending.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            Pending p = entry.getValue();
            if (!p.available) continue;
            p.waiting.removeIf(id -> offer.test(id, entry.getKey()));
            if (p.waiting.isEmpty()) it.remove();
            else pendingDeliveries = true;
        }
    }

    public void onDisconnect(UUID id) {
        var it = pending.values().iterator();
        while (it.hasNext()) {
            Pending p = it.next();
            if (p.waiting.remove(id) && p.waiting.isEmpty() && !p.serverRequested) {
                it.remove();
            } else if (p.queried.remove(id) && id.equals(p.donor)) {
                p.next = 0;
                nextPoll = 0;
            }
        }
    }

    public void clear() {
        pending.clear();
        pendingDeliveries = false;
        nextPoll = 0;
    }
}
