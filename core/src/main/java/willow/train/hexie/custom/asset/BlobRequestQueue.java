package willow.train.hexie.custom.asset;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Exponential backoff retry queue for missing content-addressed blob hashes.
 *
 * <p>Escalates retry delays from {@value #INITIAL_RETRY_MS} ms up to {@value #MAX_RETRY_MS} ms so missing
 * blobs neither hammer the server every 3 seconds nor give up permanently after a transient loss or repair.
 */
public final class BlobRequestQueue {
    public static final long INITIAL_RETRY_MS = 3_000L;
    public static final long MAX_RETRY_MS = 60_000L;
    private static final int MAX_BACKOFF_SHIFT = 5;

    private static final class Request {
        long nextAttemptMs;
        int attempts;
    }

    private final long initialRetryMs;
    private final long maxRetryMs;
    private final Map<String, Request> requests = new LinkedHashMap<>();

    public BlobRequestQueue() {
        this(INITIAL_RETRY_MS, MAX_RETRY_MS);
    }

    public BlobRequestQueue(long initialRetryMs, long maxRetryMs) {
        if (initialRetryMs <= 0L || maxRetryMs < initialRetryMs) {
            throw new IllegalArgumentException(
                    "Invalid backoff bounds: initial=" + initialRetryMs + ", max=" + maxRetryMs);
        }
        this.initialRetryMs = initialRetryMs;
        this.maxRetryMs = maxRetryMs;
    }

    /** Enqueues a missing hash if not already tracked (preserving backoff state if already queued). */
    public synchronized void markMissing(String hash) {
        if (ContentAddressedBlobStore.validHash(hash)) {
            requests.computeIfAbsent(hash, ignored -> new Request());
        }
    }

    /** Alias for {@link #markMissing(String)}. */
    public synchronized void enqueue(String hash) {
        markMissing(hash);
    }

    /** Marks a hash as received and removes it from the retry queue. */
    public synchronized void onReceived(String hash) {
        if (hash != null) {
            requests.remove(hash);
        }
    }

    /** Alias for {@link #onReceived(String)}. */
    public synchronized void complete(String hash) {
        onReceived(hash);
    }

    /**
     * Polls up to {@code limit} due hashes as of {@code nowMs}, pruning any that {@code available} now
     * reports as locally present, and advances exponential backoff for every polled hash.
     */
    public synchronized List<String> pollDue(long nowMs, int limit, Predicate<String> available) {
        if (limit <= 0 || requests.isEmpty()) {
            return List.of();
        }
        List<String> batch = new ArrayList<>(Math.min(limit, requests.size()));
        var it = requests.entrySet().iterator();
        while (it.hasNext() && batch.size() < limit) {
            var entry = it.next();
            Request req = entry.getValue();
            if (nowMs < req.nextAttemptMs) {
                continue;
            }
            String hash = entry.getKey();
            if (available != null && available.test(hash)) {
                it.remove();
                continue;
            }
            batch.add(hash);
            scheduleRetry(req, nowMs);
        }
        return batch.isEmpty() ? List.of() : List.copyOf(batch);
    }

    /** Give a visible miss priority over prefetch without bypassing an existing retry timer. */
    synchronized boolean claimMissing(String hash, long nowMs) {
        if (!ContentAddressedBlobStore.validHash(hash)) return false;
        Request request = requests.computeIfAbsent(hash, ignored -> new Request());
        if (nowMs < request.nextAttemptMs) return false;
        scheduleRetry(request, nowMs);
        return true;
    }

    private void scheduleRetry(Request req, long nowMs) {
        long delay = Math.min(maxRetryMs, initialRetryMs << Math.min(req.attempts++, MAX_BACKOFF_SHIFT));
        req.nextAttemptMs = nowMs + delay;
    }

    /** Alias for {@link #pollDue(long, int, Predicate)}. */
    public synchronized List<String> poll(long nowMs, int limit, Predicate<String> available) {
        return pollDue(nowMs, limit, available);
    }

    public synchronized boolean isPending(String hash) {
        return hash != null && requests.containsKey(hash);
    }

    public synchronized int size() {
        return requests.size();
    }

    public synchronized void clear() {
        requests.clear();
    }
}
