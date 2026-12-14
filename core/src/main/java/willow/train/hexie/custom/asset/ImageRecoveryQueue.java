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
        long next;
        Pending(long now) { expires = now + PROBE_WINDOW_MS; }
    }

    private final Map<Image, Pending> pending = new LinkedHashMap<>();
    private long nextPoll;

    public void request(Image image, UUID requester, long now) {
        Pending p = pending.get(image);
        if (p == null || now >= p.expires) {
            if (p == null && pending.size() >= MAX_PENDING) {
                var oldest = pending.values().iterator();
                if (now < oldest.next().expires) return;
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
        Pending p = pending.get(new Image(hash, null));
        if (p == null || now >= p.expires) return true;
        if (p.waiting.contains(player) || !p.queried.add(player)) return false;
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
            p.queried.add(candidate);
            result.add(new Query(candidate, image));
            if (sticker) stickerBudget--;
            else paintBudget--;
        }
        return result;
    }

    public Set<UUID> complete(Image image) {
        Pending p = pending.remove(image);
        return p == null ? Set.of() : Set.copyOf(p.waiting);
    }

    /** Probes stay in the requester's dimension, but the verified image store is shared. */
    public Set<UUID> completeSticker(String hash) {
        Set<UUID> recipients = new HashSet<>();
        pending.entrySet().removeIf(entry -> {
            Image image = entry.getKey();
            if (image.dimension() == null || !image.hash().equals(hash)) return false;
            recipients.addAll(entry.getValue().waiting);
            return true;
        });
        return recipients;
    }

    public void onDisconnect(UUID id) {
        var it = pending.values().iterator();
        while (it.hasNext()) {
            Pending p = it.next();
            if (p.waiting.remove(id) && p.waiting.isEmpty() && !p.serverRequested) {
                it.remove();
            } else if (p.queried.remove(id)) {
                p.next = 0;
                nextPoll = 0;
            }
        }
    }

    public void clear() { pending.clear(); }
}
