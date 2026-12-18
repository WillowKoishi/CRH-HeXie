package willow.train.hexie.custom.asset;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Discovery queues an image once. Renewed render demand or an interrupted transfer
 * can retry it. The per-tick drain only visits queued requests.
 */
final class ImageRequestQueue {
    private static final int MAX_ATTEMPTS = 3;
    private static final long REARM_MS = 30_000;
    private static final int MAX_STICKERS_IN_FLIGHT = 2;
    private static final long STICKER_INTERVAL_MS = 100;

    private static final class Attempt {
        long lastDemand;
        long next;
        int count;
        boolean interrupted;
    }

    private final Set<String> ready = new LinkedHashSet<>();
    private final Map<String, Attempt> sent = new HashMap<>();
    private final Map<String, Long> inFlight = new HashMap<>();
    private long nextSticker;

    synchronized void markMissing(String hash) {
        if (!sent.containsKey(hash)) ready.add(hash);
    }

    private boolean due(String hash, long now) {
        Attempt attempt = sent.get(hash);
        if (attempt == null) return true;
        // A visible block keeps issuing demand. Measure the cooldown from the last
        // actual request or negative reply, not from the most recent render frame.
        if (attempt.count >= MAX_ATTEMPTS && now - attempt.lastDemand >= REARM_MS) {
            attempt.count = 0;
        }
        return attempt.count < MAX_ATTEMPTS && now >= attempt.next;
    }

    private void dispatched(String hash, long now) {
        Attempt attempt = sent.computeIfAbsent(hash, ignored -> new Attempt());
        attempt.interrupted = false;
        attempt.lastDemand = now;
        attempt.next = now + (BlobRequestQueue.INITIAL_RETRY_MS << attempt.count++);
        inFlight.put(hash, now + BlobRequestQueue.INITIAL_RETRY_MS);
    }

    /** Keep login prefetch bounded even when many pages of hashes arrive before the first PNG. */
    synchronized int paintSlots(long now, int limit) {
        inFlight.values().removeIf(deadline -> now >= deadline);
        return Math.min(limit, CustomClientAssetManager.DEFAULT_MAX_BATCH_REQUEST * 2 - inFlight.size());
    }

    synchronized void interrupted(String hash, long now) {
        Attempt attempt = sent.get(hash);
        if (attempt == null || attempt.interrupted || attempt.count >= MAX_ATTEMPTS) return;
        attempt.interrupted = true;
        inFlight.remove(hash);
        attempt.next = now + BlobRequestQueue.INITIAL_RETRY_MS;
        ready.add(hash);
    }

    synchronized boolean claimMissing(String hash, long now) {
        if (!due(hash, now)) return false;
        ready.remove(hash);
        dispatched(hash, now);
        return true;
    }

    synchronized void requestSticker(String hash, long now) {
        if (due(hash, now)) ready.add(hash);
    }

    synchronized void cancelQueued(String hash) {
        ready.remove(hash);
    }

    synchronized List<String> pollSticker(long now, int limit, Predicate<String> available) {
        if (limit <= 0 || now < nextSticker || ready.isEmpty()) return List.of();
        inFlight.values().removeIf(deadline -> now >= deadline);
        if (inFlight.size() >= MAX_STICKERS_IN_FLIGHT) return List.of();
        List<String> batch = pollDue(now, 1, available);
        if (!batch.isEmpty()) {
            nextSticker = now + STICKER_INTERVAL_MS;
        }
        return batch;
    }

    List<String> pollDue(long now, int limit, Predicate<String> available) {
        return pollDue(now, limit, available, hash -> true);
    }

    synchronized List<String> pollDue(long now, int limit, Predicate<String> available, Predicate<String> eligible) {
        if (limit <= 0 || ready.isEmpty()) return List.of();
        List<String> batch = new ArrayList<>(Math.min(ready.size(), limit));
        var it = ready.iterator();
        while (it.hasNext() && batch.size() < limit) {
            String hash = it.next();
            if (!eligible.test(hash) || !due(hash, now)) continue;
            it.remove();
            if (available.test(hash)) {
                sent.remove(hash);
                inFlight.remove(hash);
                continue;
            }
            dispatched(hash, now);
            batch.add(hash);
        }
        return List.copyOf(batch);
    }

    synchronized boolean requested(String hash) {
        return sent.containsKey(hash);
    }

    synchronized void progress(String hash, long now) {
        Attempt attempt = sent.get(hash);
        if (attempt == null || attempt.interrupted) return;
        ready.remove(hash);
        long deadline = now + BlobRequestQueue.INITIAL_RETRY_MS;
        attempt.next = Math.max(attempt.next, deadline);
        attempt.lastDemand = now;
        inFlight.replace(hash, deadline);
    }

    synchronized void unavailable(String hash, long now) {
        // A recovery query to a potential donor isn't a reply to a download.
        Attempt attempt = sent.get(hash);
        if (attempt == null) return;
        ready.remove(hash);
        inFlight.remove(hash);
        attempt.count = MAX_ATTEMPTS;
        attempt.lastDemand = now;
        attempt.next = now + REARM_MS;
    }

    synchronized void availableAgain(String hash) {
        Attempt attempt = sent.get(hash);
        if (attempt != null && attempt.count >= MAX_ATTEMPTS) onReceived(hash);
    }

    synchronized void onReceived(String hash) {
        ready.remove(hash);
        sent.remove(hash);
        inFlight.remove(hash);
    }

    synchronized void clear() {
        ready.clear();
        sent.clear();
        inFlight.clear();
        nextSticker = 0;
    }
}
